// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.BackoffPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import lying.fengfeng.foodrecords.entities.FoodInfo
import lying.fengfeng.foodrecords.repository.AppRepo
import okhttp3.Call
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

internal enum class SyncPhase { LOCAL, WAITING, SYNCING, READY, ERROR, AUTH, RESTORE, QUOTA }
internal data class SyncView(val origin: String = "", val member: MemberInfo? = null,
                             val pending: Int = 0, val conflicts: List<SyncConflict> = emptyList(),
                             val phase: SyncPhase = SyncPhase.LOCAL)
internal data class InventoryScope(val generation: String, val family: FamilyStore?, val stableKey: String?)
internal object FamilySync {
    private val lock = Any()
    private val workerMutex = Mutex()
    private val _view = MutableStateFlow(SyncView())
    val view = _view.asStateFlow()
    private val _scope = MutableStateFlow("local")
    val scope = _scope.asStateFlow()
    private lateinit var context: Context
    private lateinit var credentials: FamilyCredentials
    private data class Active(val session: FamilySession, val store: FamilyStore, val generation: String)
    @Volatile private var active: Active? = null
    private val calls = mutableSetOf<Call>()
    private val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    private const val NOW = "family-sync-now"
    private const val PERIOD = "family-sync-periodic"

    fun initialize(ctx: Context) {
        context = ctx.applicationContext
        credentials = FamilyCredentials(context)
        val session = try { credentials.load() } catch (_: Exception) {
            runCatching { credentials.clear() }
            _view.value = SyncView(phase = SyncPhase.AUTH); null
        }
        if (session != null) {
            val a = createActive(session)
            synchronized(lock) {
                active = a
                _scope.value = a.generation
                _view.value = SyncView(session.origin, session.member, phase = SyncPhase.WAITING)
            }
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                synchronized(lock) {
                    if (current(a)) {
                        try {
                            val blocked = a.store.blockedReason()?.let { SyncPhase.valueOf(it) }
                            refreshLocked(a, blocked ?: SyncPhase.WAITING)
                        } catch (_: Exception) { _view.value = _view.value.copy(phase = SyncPhase.ERROR) }
                    }
                }
            }
            schedule()
        }
    }
    private fun createActive(session: FamilySession) = Active(session,
        FamilyStore(File(File(context.noBackupFilesDir, "family-inventories"), session.storageId)),
        UUID.randomUUID().toString())

    fun capture(): InventoryScope = synchronized(lock) { InventoryScope(_scope.value, active?.store, active?.session?.storageId) }

    /** Hold only across a short local DB transaction. No network operation under this lock. */
    fun <T> access(expected: InventoryScope, block: (FamilyStore?) -> T): T = synchronized(lock) {
        check(expected.generation == _scope.value && expected.family === active?.store &&
            expected.stableKey == active?.session?.storageId) { "Inventory switched" }
        block(expected.family)
    }
    private fun current(a: Active): Boolean = active === a

    suspend fun connect(rawOrigin: String, secret: String, name: String, isInvite: Boolean, copyPersonal: Boolean) =
        withContext(Dispatchers.IO) {
            require(secret.trim().isNotEmpty() && secret.length <= 512 && secret.none { it.isISOControl() })
            val origin = canonicalEndpoint(rawOrigin)
            require(active == null) { "Already connected" }
            // Re-auth from an unreadable keystore session, never reuse the inaccessible key.
            if (_view.value.phase == SyncPhase.AUTH) credentials.clear()
            val personalCopy = if (copyPersonal) AppRepo.getPersonalFoodInfo().also { foods ->
                foods.forEach { it.toJson().toFood() } // validate before consuming a one-use invitation
            } else emptyList()
            val token: String
            var joined: JSONObject? = null
            if (isInvite) {
                require(name.trim().isNotEmpty() && name.length <= 80)
                joined = FamilyProtocol.successful(FamilyProtocol.call(origin, "/v1/join", payload =
                    JSONObject().put("invite", secret.trim()).put("name", name.trim())))
                token = joined.getString("token")
            } else token = secret.trim()
            require(token.length in 16..512 && !token.any { it.isWhitespace() || it.isISOControl() })
            val member = FamilyProtocol.me(origin, token)
            joined?.let { require(it.getString("member_id") == member.memberId &&
                it.getString("family_id") == member.familyId) }
            val a = createActive(FamilySession(origin, token, member))
            synchronized(lock) {
                check(active == null)
                if (copyPersonal) a.store.copyPersonalOnce(personalCopy)
                a.store.blockedReason(null)
                credentials.save(a.session)
                active = a
                _scope.value = a.generation
                refreshLocked(a, SyncPhase.WAITING)
            }
            AppRepo.notifyInventoryChanged()
            schedule()
        }

    suspend fun logout() = withContext(Dispatchers.IO) {
        val error = synchronized(lock) {
            // Stop all network activity even if Keystore/file cleanup fails.
            active = null
            calls.forEach { it.cancel() }
            calls.clear()
            val cleanup = runCatching { credentials.clear() }.exceptionOrNull()
            _scope.value = UUID.randomUUID().toString()
            _view.value = SyncView(phase = if (cleanup == null) SyncPhase.LOCAL else SyncPhase.AUTH)
            cleanup
        }
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(NOW)
        wm.cancelUniqueWork(PERIOD)
        AppRepo.notifyInventoryChanged()
        if (error != null) throw error
    }

    private fun refreshLocked(a: Active, phase: SyncPhase = _view.value.phase) {
        if (!current(a)) return
        _view.value = SyncView(a.session.origin, a.session.member, a.store.pendingCount(), a.store.conflicts(), phase)
    }
    fun inventoryChanged() {
        synchronized(lock) { active?.let { refreshLocked(it) } }
        request(append = true)
    }

    fun schedule() {
        if (active == null) return
        val wm = WorkManager.getInstance(context)
        wm.enqueueUniquePeriodicWork(PERIOD, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<FamilySyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints).build())
        request()
    }
    fun request(append: Boolean = false) {
        if (active == null) return
        WorkManager.getInstance(context).enqueueUniqueWork(NOW,
            if (append) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<FamilySyncWorker>().setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build())
    }
    suspend fun retry() = withContext(Dispatchers.IO) {
        synchronized(lock) { active?.let { it.store.blockedReason(null); refreshLocked(it, SyncPhase.WAITING) } }
        schedule()
    }

    private fun request(a: Active, path: String, payload: JSONObject? = null): HttpResult =
        FamilyProtocol.call(a.session.origin, path, a.session.token, payload,
            before = { call -> synchronized(lock) {
                if (!current(a)) throw IOException("Disconnected")
                calls.add(call)
            } }, after = { call -> synchronized(lock) { calls.remove(call) } })

    private fun assertCurrent(a: Active) { if (!current(a)) throw IOException("Disconnected") }

    private fun pull(a: Active, onChanges: () -> Unit) {
        repeat(40) {
            val cursor = synchronized(lock) { assertCurrent(a); a.store.cursor() }
            val response = FamilyProtocol.successful(request(a, "/v1/changes?cursor=$cursor&limit=100"))
            val array = response.getJSONArray("changes")
            require(array.length() <= 100)
            val changes = (0 until array.length()).map { RemoteChange.parse(array.getJSONObject(it)) }
            val next = response.getLong("cursor")
            val more = response.getBoolean("has_more")
            require(!more || next > cursor)
            synchronized(lock) { assertCurrent(a); a.store.pull(changes, next) }
            if (changes.isNotEmpty()) onChanges()
            if (!more) return
        }
        throw IOException("More pages")
    }

    suspend fun synchronize(): Boolean = workerMutex.withLock {
        withContext(Dispatchers.IO) {
            val a = active ?: return@withContext true
            var changed = false
            val onChanges = { changed = true; AppRepo.notifyInventoryChanged(scheduleReminder = false) }
            try {
                synchronized(lock) {
                    if (!current(a)) return@withContext true
                    a.store.blockedReason()?.let { reason ->
                        refreshLocked(a, SyncPhase.valueOf(reason)); return@withContext true
                    }
                    refreshLocked(a, SyncPhase.SYNCING)
                }
                pull(a, onChanges)
                var exhausted = true
                for (index in 0 until 150) {
                    val operation = synchronized(lock) { assertCurrent(a); a.store.next() }
                    if (operation == null) { exhausted = false; break }
                    val response = request(a, "/v1/operations", operation.request)
                    synchronized(lock) {
                        assertCurrent(a)
                        when (response.code) {
                            in 200..299 -> a.store.accepted(operation, RemoteChange.parse(response.json.getJSONObject("change")))
                            409 -> if (response.json.optString("error") == "conflict") a.store.conflict(operation,
                                response.json.optJSONObject("current")?.let(RemoteChange::parse), "concurrent")
                            else throw SyncHttpException(response.code, response.json.optString("error"))
                            400, 413, 422 -> a.store.conflict(operation, null, "invalid")
                            else -> throw SyncHttpException(response.code, response.json.optString("error"))
                        }
                        refreshLocked(a)
                    }
                    onChanges()
                }
                pull(a, onChanges)
                synchronized(lock) { refreshLocked(a, SyncPhase.READY) }
                !exhausted
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                synchronized(lock) {
                    if (!current(a)) return@withContext true
                    val phase = when {
                        e is SyncHttpException && e.code in listOf(401,403) -> SyncPhase.AUTH
                        e is SyncHttpException && e.code == 409 -> SyncPhase.RESTORE
                        e is SyncHttpException && e.code == 429 -> SyncPhase.QUOTA
                        else -> SyncPhase.ERROR
                    }
                    val blocked = phase != SyncPhase.ERROR
                    if (blocked) runCatching { a.store.blockedReason(phase.name) }
                    if (runCatching { refreshLocked(a, phase) }.isFailure) _view.value = _view.value.copy(phase = phase)
                    blocked
                }
            } finally {
                if (changed && current(a)) AppRepo.notifyInventoryChanged()
            }
        }
    }

    suspend fun resolve(conflict: SyncConflict, keepLocal: Boolean) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            check(_view.value.phase != SyncPhase.SYNCING) { "Sync in progress" }
            active?.let { it.store.resolve(conflict, keepLocal); refreshLocked(it) }
        }
        AppRepo.notifyInventoryChanged()
        request()
    }

    suspend fun createInvite(): Pair<String, Long> = withContext(Dispatchers.IO) {
        val a = active ?: error("Disconnected")
        require(a.session.member.role == "owner")
        val json = FamilyProtocol.successful(request(a, "/v1/invites", JSONObject().put("ttl_seconds", 3600)))
        assertCurrent(a)
        json.getString("invite") to json.getLong("expires_at")
    }
    suspend fun members(): List<FamilyMember> = withContext(Dispatchers.IO) {
        val a = active ?: error("Disconnected")
        val array = FamilyProtocol.successful(request(a, "/v1/members")).getJSONArray("members")
        assertCurrent(a)
        (0 until array.length()).map {
            array.getJSONObject(it).let { m -> FamilyMember(m.getString("member_id"), m.getString("member_name"),
                m.getString("role"), m.getBoolean("revoked")) }
        }
    }
    suspend fun revoke(memberId: String) = withContext(Dispatchers.IO) {
        val a = active ?: error("Disconnected")
        require(memberId != a.session.member.memberId && a.session.member.role == "owner")
        FamilyProtocol.successful(request(a, "/v1/members/revoke", JSONObject().put("member_id", memberId)))
        assertCurrent(a)
    }
}

class FamilySyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = if (FamilySync.synchronize()) Result.success() else Result.retry()
}
