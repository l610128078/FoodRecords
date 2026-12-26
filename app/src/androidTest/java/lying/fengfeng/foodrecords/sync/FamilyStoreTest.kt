// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.sync

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import lying.fengfeng.foodrecords.entities.FoodInfo
import lying.fengfeng.foodrecords.repository.AppRepo
import lying.fengfeng.foodrecords.backup.CsvBackup
import lying.fengfeng.foodrecords.catalog.FoodCatalogRepository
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
    @Test fun multipleEditsAndInvalidResolutionAreDurable() = withStore { store, dir ->
        val item = food()
        store.put(item)
        val first = store.next()!!
        store.put(item.copy(tips = "second"), item)
        val reopened = FamilyStore(dir)
        assertEquals(first.request.toString(), reopened.next()!!.request.toString())
        reopened.accepted(first, RemoteChange(item.uuid, 1, 1, item.toJson().toString()))
        val next = reopened.next()!!
        assertNotEquals(first.opId, next.opId)
        assertEquals(1L, next.request.getLong("base_revision"))
        reopened.conflict(next, null, "invalid")
        assertNull(reopened.next())
        assertEquals("second", reopened.list().single().tips)
        reopened.put(item.copy(tips = "fixed"), item.copy(tips = "second"))
        reopened.resolve(reopened.conflicts().single(), true)
        val corrected = reopened.next()!!
        assertNotEquals(next.opId, corrected.opId)
        assertEquals("fixed", corrected.request.getJSONObject("food").getString("tips"))
    }

    @Test fun staleEditorNeverOverwritesNewRemote() = withStore { store, _ ->
        val original = food()
        val newer = original.copy(tips = "another writer")
        store.pull(listOf(RemoteChange(original.uuid, 1, 1, original.toJson().toString())), 1)
        store.pull(listOf(RemoteChange(original.uuid, 2, 2, newer.toJson().toString())), 2)
        store.put(original.copy(foodName = "mine"), original)
        assertNull(store.next())
        val conflict = store.conflicts().single()
        assertEquals("mine", conflict.local?.foodName)
        assertEquals("another writer", conflict.remote?.tips)
        store.resolve(conflict, false)
        assertEquals(newer, store.list().single())
    }

    @Test fun distinctMemberStoresCannotReadOrQueueEachOthersRecords() = withStore { first, dir ->
        val secondDir = File(dir, "separate-member")
        val second = FamilyStore(secondDir)
        val item = food()
        first.put(item)
        assertEquals(1, first.pendingCount())
        assertTrue(second.list().isEmpty())
        assertNull(second.next())
        assertEquals(0L, second.cursor())
        second.put(item.copy(tips = "second"))
        assertEquals("", first.list().single().tips)
        assertEquals("second", second.list().single().tips)
    }
    @Test fun priorAckNeverClearsStaleEditorConflict() = withStore { store, _ ->
        val original = food()
        store.put(original)
        val frozen = store.next()!!
        val localEdit = original.copy(tips = "before stale editor")
        store.put(localEdit, original)
        val staleDraft = original.copy(foodName = "stale edit")
        store.put(staleDraft, original)
        assertEquals("concurrent", store.conflicts().single().reason)
        store.accepted(frozen, RemoteChange(original.uuid, 1, 1, original.toJson().toString()))
        assertEquals("concurrent", store.conflicts().single().reason)
        assertNull(store.next())
        assertEquals(staleDraft, store.list().single())
    }
    @Test fun invalidConflictCannotBeResentUnchanged() = withStore { store, _ ->
        val item = food()
        store.put(item)
        store.conflict(store.next()!!, null, "invalid")
        val conflict = store.conflicts().single()
        try { store.resolve(conflict, true); fail("Invalid conflict replayed") }
        catch (_: IllegalArgumentException) {}
        assertEquals(1, store.pendingCount())
        assertNull(store.next())
        assertEquals(item, store.list().single())
    }
    @Test fun receiptConsentAndStableRetryAreAtomicAcrossReopen() = withStore { store, dir ->
        val rows = listOf(food(), food()).map { it.copy(productionDate = "0", shelfLife = "0", expirationDate = "1772946000000") }
        try { store.importReceipt(rows, false); fail("Shared receipt without consent") }
        catch (_: IllegalArgumentException) {}
        assertTrue(store.list().isEmpty())
        assertEquals(0, store.pendingCount())
        store.importReceipt(rows, true)
        val first = store.next()!!.request.toString()
        val reopened = FamilyStore(dir)
        reopened.importReceipt(rows, true)
        assertEquals(rows.toSet(), reopened.list().toSet())
        assertEquals(2, reopened.pendingCount())
        assertEquals(first, reopened.next()!!.request.toString())
        try {
            reopened.importReceipt(listOf(rows[0], rows[1].copy(uuid = UUID.randomUUID().toString())), true)
            fail("Mixed previously imported and new records accepted")
        } catch (_: IllegalArgumentException) {}
        assertEquals(2, reopened.list().size)
        assertEquals(2, reopened.pendingCount())
    }
    @Test fun invalidReceiptRowsNeverWriteAnyPersonalOrSharedRecords() = withStore { store, _ ->
        val valid = food().copy(productionDate = "0", shelfLife = "0", expirationDate = "1772946000000")
        val personalScope = AppRepo.inventoryScope()
        val before = AppRepo.getAllFoodInfo(personalScope).toSet()
        val invalidRows = listOf(valid.copy(uuid = UUID.randomUUID().toString(), expirationDate = "0"),
            valid.copy(uuid = UUID.randomUUID().toString(), amount = 0))
        invalidRows.forEach { invalid ->
            val batch = listOf(valid, invalid)
            try { store.importReceipt(batch, true); fail("Invalid shared receipt accepted") }
            catch (_: IllegalArgumentException) {}
            try { AppRepo.importReceipt(batch.map { CsvBackup.Entry(it, null) }, personalScope, false); fail("Invalid personal receipt accepted") }
            catch (_: IllegalArgumentException) {}
            assertTrue(store.list().isEmpty())
            assertEquals(0, store.pendingCount())
            assertEquals(before, AppRepo.getAllFoodInfo(personalScope).toSet())
        }
    }
    @Test fun receiptCapturedScopeCannotWriteAfterInventorySwitch() {
        val captured = AppRepo.inventoryScope()
        val stale = captured.copy(generation = UUID.randomUUID().toString())
        val item = food().copy(productionDate = "0", shelfLife = "0", expirationDate = "1772946000000")
        val before = AppRepo.getAllFoodInfo(captured).toSet()
        try {
            AppRepo.importReceipt(listOf(CsvBackup.Entry(item, null)), stale, true)
            fail("Stale receipt scope wrote to inventory")
        } catch (_: IllegalStateException) {}
        assertEquals(before, AppRepo.getAllFoodInfo(captured).toSet())
    }
    @Test fun bundledCatalogIsReviewedAndAvailableWithoutFamilyCredentials() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        assertNull(FoodCatalogRepository.currentOrigin())
        val references = FoodCatalogRepository.references(ctx)
        assertNull(references.serverUnverified)
        assertTrue(references.view(true).reviewedForApplication)
        assertTrue(references.reviewed.version.revision > 0)
        assertEquals("615f46ef2e3c79685964d08cafeb9b8e558073ecc4f51dafc4c85c84992768bd",
            java.security.MessageDigest.getInstance("SHA-256").digest(ctx.assets.open(FoodCatalogRepository.SEED_ASSET).use { it.readBytes() })
                .joinToString("") { "%02x".format(it) })
    }
    @Test fun keystoreCredentialRoundTripAndTamperDetection() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val suffix = UUID.randomUUID().toString()
        val fileName = "family-test-$suffix.enc"
        val alias = "family-test-$suffix"
        val path = File(ctx.noBackupFilesDir, fileName)
        val credentials = FamilyCredentials(ctx, fileName, alias)
        val token = "secret-for-instrumentation-test-$suffix"
        val member = MemberInfo(UUID.randomUUID().toString(), "family", UUID.randomUUID().toString(), "member", "owner")
        val session = FamilySession("https://example.com", token, member)
        try {
            credentials.save(session)
            val encrypted = path.readBytes()
            assertFalse(String(encrypted, Charsets.ISO_8859_1).contains(token))
            val key = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(alias, null)
            assertNotNull(key)
            assertNull(key.encoded)
            assertEquals(session, FamilyCredentials(ctx, fileName, alias).load())
            encrypted[encrypted.lastIndex] = (encrypted.last().toInt() xor 1).toByte()
            path.writeBytes(encrypted)
            try { credentials.load(); fail("Tampered ciphertext accepted") }
            catch (_: java.security.GeneralSecurityException) {}
        } finally { credentials.clear() }
        assertNull(credentials.load())
    }
}
