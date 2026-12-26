// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.sync

import lying.fengfeng.foodrecords.backup.CsvBackup
import lying.fengfeng.foodrecords.receipt.validateReceiptFood
import android.database.sqlite.SQLiteDatabase
import lying.fengfeng.foodrecords.entities.FoodInfo
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal data class SyncConflict(val id: String, val local: FoodInfo?, val remote: FoodInfo?, val reason: String, val remoteRevision: Long)
internal data class PendingOperation(val opId: String, val id: String, val request: JSONObject, val expected: String?)

/**
 * Separate no-backup database per verified origin/family/member. Optimistic record and outbox
 * changes commit in the SAME SQLite transaction. No call to the personal Room database.
 */
internal class FamilyStore(private val directory: File) {
    private data class Record(val local: String?, val revision: Long,
                              val remote: String?, val remoteRevision: Long, val conflict: String?)

    private fun <T> database(block: (SQLiteDatabase) -> T): T {
        require(directory.mkdirs() || directory.isDirectory)
        return SQLiteDatabase.openOrCreateDatabase(File(directory, "inventory.db"), null).use { db ->
            db.execSQL("CREATE TABLE IF NOT EXISTS records(id TEXT PRIMARY KEY,local TEXT,revision INTEGER NOT NULL DEFAULT 0,remote TEXT,remote_revision INTEGER NOT NULL DEFAULT 0,conflict TEXT)")
            db.execSQL("CREATE TABLE IF NOT EXISTS outbox(op_id TEXT PRIMARY KEY,id TEXT NOT NULL,kind TEXT NOT NULL,food TEXT,delta INTEGER,base INTEGER,expected TEXT)")
            db.execSQL("CREATE INDEX IF NOT EXISTS outbox_record ON outbox(id)")
            db.execSQL("CREATE TABLE IF NOT EXISTS state(key TEXT PRIMARY KEY,value TEXT NOT NULL)")
            block(db)
        }
    }
    private fun <T> tx(db: SQLiteDatabase, block: () -> T): T {
        db.beginTransaction()
        try { return block().also { db.setTransactionSuccessful() } } finally { db.endTransaction() }
    }
    private fun state(db: SQLiteDatabase, key: String): String? =
        db.rawQuery("SELECT value FROM state WHERE key=?", arrayOf(key)).use { if (it.moveToFirst()) it.getString(0) else null }
    private fun setState(db: SQLiteDatabase, key: String, value: String) {
        db.execSQL("INSERT OR REPLACE INTO state(key,value) VALUES(?,?)", arrayOf<Any?>(key, value))
    }
    private fun get(db: SQLiteDatabase, id: String): Record = db.rawQuery(
        "SELECT local,revision,remote,remote_revision,conflict FROM records WHERE id=?", arrayOf(id)
    ).use { if (it.moveToFirst()) Record(it.getString(0), it.getLong(1), it.getString(2), it.getLong(3), it.getString(4))
        else Record(null, 0, null, 0, null) }
    private fun set(db: SQLiteDatabase, id: String, record: Record) {
        db.execSQL("INSERT OR REPLACE INTO records(id,local,revision,remote,remote_revision,conflict) VALUES(?,?,?,?,?,?)",
            arrayOf<Any?>(id, record.local, record.revision, record.remote, record.remoteRevision, record.conflict))
    }
    private fun pending(db: SQLiteDatabase, id: String): Boolean =
        db.rawQuery("SELECT 1 FROM outbox WHERE id=? LIMIT 1", arrayOf(id)).use { it.moveToFirst() }
    private fun enqueue(db: SQLiteDatabase, id: String, kind: String, food: String?, delta: Int?, expected: String?) {
        db.execSQL("INSERT INTO outbox(op_id,id,kind,food,delta,base,expected) VALUES(?,?,?,?,?,NULL,?)",
            arrayOf<Any?>(UUID.randomUUID().toString(), id, kind, food, delta, expected))
    }
    private fun jsonFood(encoded: String?): FoodInfo? = encoded?.let { JSONObject(it).toFood() }

    @Synchronized fun list(): List<FoodInfo> = database { db ->
        db.rawQuery("SELECT local FROM records WHERE local IS NOT NULL", null).use { c ->
            buildList { while (c.moveToNext()) add(JSONObject(c.getString(0)).toFood()) }
        }
    }
    @Synchronized fun put(food: FoodInfo, expected: FoodInfo? = null) = database { db -> tx(db) {
        require(validId(food.uuid) && food.amount >= 0)
        val old = get(db, food.uuid)
        val encoded = food.toJson().also { it.toFood() }.toString()
        if (jsonFood(old.local) != food) {
            val stale = expected != null && expected != jsonFood(old.local)
            val conflict = if (stale || old.conflict == "invalid" || (old.remoteRevision > 0 && old.remote == null)) "concurrent" else old.conflict
            set(db, food.uuid, old.copy(local = encoded, conflict = conflict))
            enqueue(db, food.uuid, "put", encoded, null, encoded)
        }
    } }
    @Synchronized fun delete(id: String, expected: FoodInfo? = null) = database { db -> tx(db) {
        val old = get(db, id)
        if (old.local != null) {
            val stale = expected != null && expected != jsonFood(old.local)
            set(db, id, old.copy(local = null, conflict = if (stale || old.conflict == "invalid") "concurrent" else old.conflict))
            enqueue(db, id, "delete", null, null, null)
        }
    } }
    @Synchronized fun quantity(id: String, delta: Int) = database { db -> tx(db) {
        val old = get(db, id)
        val food = jsonFood(old.local) ?: throw IllegalStateException("Food deleted")
        val amount = food.amount.toLong() + delta
        require(amount in 0..Int.MAX_VALUE.toLong())
        if (delta != 0) {
            val encoded = food.copy(amount = amount.toInt()).toJson().toString()
            set(db, id, old.copy(local = encoded))
            enqueue(db, id, "quantity", null, delta, encoded)
        }
    } }
    /** Import all validated rows atomically; fresh IDs avoid overwriting a shared record. */
    @Synchronized fun importBackup(entries: List<CsvBackup.Entry>): List<FoodInfo> {
        val copies = entries.map { it.copy(food = it.food.copy(uuid = UUID.randomUUID().toString())) }
        copies.forEach { it.food.toJson().toFood() }
        val installed = mutableListOf<File>()
        try {
            database { db -> tx(db) {
                copies.forEach { entry ->
                    val encoded = entry.food.toJson().toString()
                    entry.photo?.let { bytes ->
                        val file = File(picturePath(entry.food.uuid))
                        check(file.createNewFile())
                        installed += file
                        file.writeBytes(bytes)
                    }
                    set(db, entry.food.uuid, Record(encoded, 0, null, 0, null))
                    enqueue(db, entry.food.uuid, "put", encoded, null, encoded)
                }
            } }
        } catch (e: Exception) {
            installed.forEach { it.delete() }
            throw e
        }
        return copies.map { it.food }
    }

    /** Receipt rows have stable draft UUIDs. An exact complete retry adds no stock or outbox operations. */
    @Synchronized fun importReceipt(foods: List<FoodInfo>, sharedConsent: Boolean) = database { db -> tx(db) {
        require(sharedConsent)
        require(foods.isNotEmpty() && foods.size <= 200 && foods.map { it.uuid }.distinct().size == foods.size)
        foods.forEach { validateReceiptFood(it, sharedInventory = true); it.toJson().toFood() }
        val existing = foods.map { get(db, it.uuid) }
        if (foods.any { food -> db.rawQuery("SELECT 1 FROM records WHERE id=?", arrayOf(food.uuid)).use { it.moveToFirst() } }) {
            require(foods.zip(existing).all { (food, old) -> jsonFood(old.local) == food && old.conflict == null })
        } else {
            foods.forEach {
                require(!File(picturePath(it.uuid)).exists())
                val encoded = it.toJson().toString()
                set(db, it.uuid, Record(encoded, 0, null, 0, null))
                enqueue(db, it.uuid, "put", encoded, null, encoded)
            }
        }
    } }

    /** Personal stock stays intact; copying always creates fresh IDs and is one-shot per cache. */
    @Synchronized fun copyPersonalOnce(foods: List<FoodInfo>) = database { db -> tx(db) {
        if (state(db, "imported") == "1") throw IllegalStateException("Already imported into this family cache")
        foods.forEach {
            val copy = it.copy(uuid = UUID.randomUUID().toString())
            val encoded = copy.toJson().also { it.toFood() }.toString()
            set(db, copy.uuid, Record(encoded, 0, null, 0, null))
            enqueue(db, copy.uuid, "put", encoded, null, encoded)
        }
        setState(db, "imported", "1")
    } }
    @Synchronized fun hasImported(): Boolean = database { state(it, "imported") == "1" }
    @Synchronized fun cursor(): Long = database { state(it, "cursor")?.toLongOrNull() ?: 0L }
    @Synchronized fun blockedReason(): String? = database { state(it, "blocked")?.takeIf { reason -> reason.isNotBlank() } }
    @Synchronized fun blockedReason(value: String?) = database { db -> tx(db) { setState(db, "blocked", value ?: "") } }
    @Synchronized fun pendingCount(): Int = database { db ->
        db.rawQuery("SELECT count(*) FROM outbox", null).use { it.moveToFirst(); it.getInt(0) }
    }
    @Synchronized fun conflicts(): List<SyncConflict> = database { db ->
        db.rawQuery("SELECT id,local,remote,conflict,remote_revision FROM records WHERE conflict IS NOT NULL", null).use { c ->
            buildList { while (c.moveToNext()) add(SyncConflict(c.getString(0), jsonFood(c.getString(1)),
                jsonFood(c.getString(2)), c.getString(3), c.getLong(4))) }
        }
    }
    @Synchronized fun pull(changes: List<RemoteChange>, cursor: Long) = database { db -> tx(db) {
        val previous = state(db, "cursor")?.toLongOrNull() ?: 0
        require(cursor >= previous && changes.all { it.sequence > previous && it.sequence <= cursor })
        require(changes.zipWithNext().all { (a,b) -> a.sequence < b.sequence })
        changes.forEach { change ->
            val old = get(db, change.id)
            if (change.revision > old.remoteRevision) {
                val dirty = pending(db, change.id)
                set(db, change.id, old.copy(
                    local = if (dirty) old.local else change.food,
                    revision = if (dirty) old.revision else change.revision,
                    remote = change.food, remoteRevision = change.revision))
            }
        }
        setState(db, "cursor", cursor.toString())
    } }

    /** Freeze the request revision before first transmission, including future retries. */
    @Synchronized fun next(): PendingOperation? = database { db -> tx(db) {
        db.rawQuery("""SELECT o.op_id,o.id,o.kind,o.food,o.delta,o.base,o.expected FROM outbox o
          JOIN records r ON r.id=o.id WHERE r.conflict IS NULL ORDER BY o.rowid LIMIT 1""", null).use { c ->
            if (!c.moveToFirst()) return@tx null
            val opId = c.getString(0)
            val id = c.getString(1)
            val kind = c.getString(2)
            val base = if (c.isNull(5)) get(db, id).revision else c.getLong(5)
            if (c.isNull(5)) db.execSQL("UPDATE outbox SET base=? WHERE op_id=?", arrayOf<Any?>(base, opId))
            val json = JSONObject().put("op_id", opId).put("id", id).put("base_revision", base).put("kind", kind)
            if (kind == "put") json.put("food", JSONObject(c.getString(3)))
            if (kind == "quantity") json.put("delta", c.getInt(4))
            PendingOperation(opId, id, json, c.getString(6))
        }
    } }

    @Synchronized fun accepted(op: PendingOperation, change: RemoteChange) = database { db -> tx(db) {
        require(change.id == op.id)
        // Replaying a lost response is safe: if the operation was already removed, ignore it.
        if (db.delete("outbox", "op_id=?", arrayOf(op.opId)) == 0) return@tx
        val old = get(db, op.id)
        val newest = if (change.revision >= old.remoteRevision) change.food else old.remote
        val rev = maxOf(change.revision, old.remoteRevision)
        if (!pending(db, op.id)) {
            set(db, op.id, Record(newest, rev, newest, rev, null))
        } else {
            // If another writer changed fields while a quantity operation was pending, a later
            // absolute write cannot silently replay a stale snapshot. Ask the user first.
            val changedUnderUs = jsonFood(op.expected) != jsonFood(change.food) || rev > change.revision
            var conflict = old.conflict
            var local = old.local
            if (changedUnderUs && conflict == null) {
                val allDeltas = db.rawQuery("SELECT kind,delta FROM outbox WHERE id=? ORDER BY rowid", arrayOf(op.id)).use { c ->
                    var total = 0L
                    var only = true
                    while (c.moveToNext()) {
                        if (c.getString(0) == "quantity") total += c.getLong(1) else only = false
                    }
                    total to only
                }
                val remoteFood = jsonFood(newest)
                val amount = (remoteFood?.amount?.toLong() ?: 0L) + allDeltas.first
                if (allDeltas.second && remoteFood != null && amount in 0..Int.MAX_VALUE.toLong())
                    local = remoteFood.copy(amount = amount.toInt()).toJson().toString()
                else conflict = "concurrent"
            }
            set(db, op.id, old.copy(local = local, revision = change.revision, remote = newest,
                remoteRevision = rev, conflict = conflict))
        }
    } }
    @Synchronized fun conflict(op: PendingOperation, current: RemoteChange?, reason: String) = database { db -> tx(db) {
        val old = get(db, op.id)
        require(current == null || current.id == op.id)
        set(db, op.id, old.copy(remote = if (current != null && current.revision >= old.remoteRevision) current.food else old.remote,
            remoteRevision = maxOf(current?.revision ?: 0, old.remoteRevision), conflict = reason))
    } }

    /** Explicit conflict resolution. No local draft is discarded without a user choice. */
    @Synchronized fun resolve(expected: SyncConflict, keepLocal: Boolean) = database { db -> tx(db) {
        val id = expected.id
        val old = get(db, id)
        check(old.conflict == expected.reason && old.remoteRevision == expected.remoteRevision &&
            jsonFood(old.local) == expected.local && jsonFood(old.remote) == expected.remote) { "Conflict changed" }
        require(!keepLocal || old.conflict != "invalid") { "Edit invalid record before retrying" }
        db.delete("outbox", "id=?", arrayOf(id))
        if (!keepLocal) set(db, id, Record(old.remote, old.remoteRevision, old.remote, old.remoteRevision, null))
        else if (old.remoteRevision > 0 && old.remote == null && old.local != null) {
            // Tombstones cannot be resurrected. Keep the draft as a fresh, explicitly chosen record.
            val copy = JSONObject(old.local).toFood().copy(uuid = UUID.randomUUID().toString())
            val encoded = copy.toJson().toString()
            set(db, id, Record(null, old.remoteRevision, null, old.remoteRevision, null))
            set(db, copy.uuid, Record(encoded, 0, null, 0, null))
            enqueue(db, copy.uuid, "put", encoded, null, encoded)
            // Keep old photo too; copying a local-only image is best-effort.
            try { File(picturePath(id)).takeIf { it.isFile }?.copyTo(File(picturePath(copy.uuid))) } catch (_: Exception) {}
        } else {
            set(db, id, old.copy(revision = old.remoteRevision, conflict = null))
            if (jsonFood(old.local) != jsonFood(old.remote)) {
                enqueue(db, id, if (old.local == null) "delete" else "put", old.local, null, old.local)
            }
        }
    } }
    fun picturePath(id: String): String {
        val pictures = File(directory, "pictures")
        require(pictures.mkdirs() || pictures.isDirectory)
        return File(pictures, digest(id)).absolutePath
    }
}
