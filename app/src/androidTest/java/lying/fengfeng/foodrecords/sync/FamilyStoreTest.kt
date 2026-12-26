package lying.fengfeng.foodrecords.sync

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import lying.fengfeng.foodrecords.entities.FoodInfo
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class FamilyStoreTest {
    private fun food(id: String = UUID.randomUUID().toString(), amount: Int = 3) =
        FoodInfo("milk", "1772946000000", "dairy", "7", "0", id, amount, "")
    private fun withStore(block: (FamilyStore, File) -> Unit) {
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.noBackupFilesDir,
            "sync-test-${UUID.randomUUID()}")
        try { block(FamilyStore(dir), dir) } finally { dir.deleteRecursively() }
    }
    @Test fun outboxIsDurableAndReplayFrozen() = withStore { store, dir ->
        val item = food()
        store.put(item)
        val first = store.next()!!
        val reopened = FamilyStore(dir)
        assertEquals(first.request.toString(), reopened.next()!!.request.toString())
        assertEquals(listOf(item), reopened.list())
        val ack = RemoteChange(item.uuid, 1, 1, item.toJson().toString())
        reopened.accepted(first, ack)
        assertEquals(0, reopened.pendingCount())
        reopened.accepted(first, ack)
        assertEquals(listOf(item), reopened.list())
    }
    @Test fun serverTombstoneAndLocalEditExplicitlyCreatesFreshId() = withStore { store, _ ->
        val item = food()
        store.pull(listOf(RemoteChange(item.uuid, 1, 1, item.toJson().toString())), 1)
        store.put(item.copy(tips = "edited"))
        val pending = store.next()!!
        val tombstone = RemoteChange(item.uuid, 2, 2, null)
        store.pull(listOf(tombstone), 2)
        assertEquals("edited", store.list().single().tips)
        store.conflict(pending, tombstone, "concurrent")
        store.resolve(store.conflicts().single(), true)
        val fresh = store.list().single()
        assertNotEquals(item.uuid, fresh.uuid)
        assertEquals("edited", fresh.tips)
        assertEquals(0L, store.next()!!.request.getLong("base_revision"))
    }
    @Test fun quantityRebasesAgainstOtherMemberEditAndConflictPreservesDraft() = withStore { store, _ ->
        val item = food()
        store.pull(listOf(RemoteChange(item.uuid, 1, 1, item.toJson().toString())), 1)
        store.quantity(item.uuid, -1)
        val first = store.next()!!
        store.quantity(item.uuid, -1)
        val serverResult = item.copy(amount = 5, tips = "other member")
        store.accepted(first, RemoteChange(item.uuid, 3, 3, serverResult.toJson().toString()))
        assertEquals(4, store.list().single().amount)
        val next = store.next()!!
        assertEquals(-1, next.request.getInt("delta"))
        store.conflict(next, RemoteChange(item.uuid, 4, 4, serverResult.copy(amount = 0).toJson().toString()), "concurrent")
        assertEquals(4, store.list().single().amount)
        store.resolve(store.conflicts().single(), false)
        assertEquals(0, store.list().single().amount)
        assertEquals(0, store.pendingCount())
    }
    @Test fun lostResponseThenNewerRemoteNeverRegresses() = withStore { store, _ ->
        val item = food()
        store.put(item)
        val op = store.next()!!
        val newer = item.copy(tips = "newer")
        store.pull(listOf(RemoteChange(item.uuid, 1, 1, item.toJson().toString()),
            RemoteChange(item.uuid, 2, 2, newer.toJson().toString())), 2)
        assertEquals(item, store.list().single())
        store.accepted(op, RemoteChange(item.uuid, 1, 1, item.toJson().toString()))
        assertEquals(newer, store.list().single())
        assertEquals(2L, store.cursor())
    }
}
