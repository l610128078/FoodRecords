// Added in the l610128078 FoodRecords community fork; Apache License 2.0.
package lying.fengfeng.foodrecords.catalog

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File

class FoodCatalogTest {
    @get:Rule val temp = TemporaryFolder()

    // Synthetic parser fixtures only. These are not a real food list or storage advice.
    private fun entry(id: String = "test-raw", name: String = "测试食材"): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("aliases", JSONArray(listOf("测试 别名", "ＡＢＣ", name)))
        .put("category", "测试").put("storage_method", "refrigerated").put("temperature", "测试温度")
        .put("conditions", "测试状态").put("min_days", 1).put("max_days", 2).put("suggested_days", 1)
        .put("evidence_url", "https://www.foodsafety.gov/test").put("notes", "测试备注")

    private fun data(revision: Int = 1, entries: JSONArray = JSONArray().put(entry())): JSONObject = JSONObject()
        .put("schema_version", 1).put("dataset_version", "2026-12-26.$revision")
        .put("updated_date", "2026-12-26").put("disclaimer", "测试说明").put("entries", entries)

    private fun parse(json: JSONObject): FoodCatalogSnapshot = FoodCatalog.parse(json.toString().toByteArray())
    private fun reject(json: JSONObject) = assertTrue(runCatching { parse(json) }.isFailure)

    @Test fun exactAliasMatchesAndAmbiguousResultsRequireSelection() {
        val snapshot = parse(data(entries = JSONArray().put(entry()).put(entry("test-cooked"))))
        assertEquals(2, snapshot.suggest("测试食材").size) // same storage food, different states
        assertEquals(2, snapshot.suggest("  测试　别名 ").size)
        assertEquals(2, snapshot.suggest("abc").size) // NFKC + case normalized
        assertEquals(2, snapshot.suggest("ＡＢＣ").size)
        assertTrue(snapshot.suggest("测试").isEmpty()) // never substring guess
        assertTrue(snapshot.suggest("测试食材味道").isEmpty())
        assertTrue(snapshot.suggest(" ").isEmpty())
        assertEquals(listOf("test-raw", "test-cooked"), snapshot.suggest("测试食材").map { it.id })
    }

    @Test fun malformedSchemaAndUnsafeRangeOrEvidenceRejected() {
        reject(data().put("schema_version", 2))
        reject(data().put("schema_version", "1"))
        reject(data().put("dataset_version", "2026-12-26.01"))
        reject(data().put("updated_date", "2026-12-25"))
        reject(data(entries = JSONArray().put(entry()).put(entry())))
        reject(data(entries = JSONArray().put(entry().put("min_days", -1))))
        reject(data(entries = JSONArray().put(entry().put("max_days", 0))))
        reject(data(entries = JSONArray().put(entry().put("suggested_days", 2))))
        reject(data(entries = JSONArray().put(entry().put("max_days", 2.5))))
        reject(data(entries = JSONArray().put(entry().put("temperature", " "))))
        reject(data(entries = JSONArray().put(entry().put("storage_method", ""))
            .put(entry("other-id"))))
        for (url in listOf("http://www.foodsafety.gov/test", "https://foodsafety.gov.example.com/test",
            "https://foodsafety.gov@invalid.example/test", "https://bad.example/test",
            "https://user@foodsafety.gov/test", "https://foodsafety.gov:1234/test")) {
            reject(data(entries = JSONArray().put(entry().put("evidence_url", url))))
        }
        assertEquals(0, parse(data(entries = JSONArray().put(entry().put("min_days", 0)
            .put("max_days", 0).put("suggested_days", 0)))).entries.single().suggestedDays)
    }

    @Test fun boundedReadsAndInvalidUtf8Rejected() {
        assertEquals(CATALOG_MAX_BYTES, FoodCatalog.readBounded(ByteArrayInputStream(ByteArray(CATALOG_MAX_BYTES))).size)
        assertTrue(runCatching { FoodCatalog.readBounded(ByteArrayInputStream(ByteArray(CATALOG_MAX_BYTES + 1))) }.isFailure)
        assertTrue(runCatching { FoodCatalog.parse(byteArrayOf(0xC3.toByte(), 0x28)) }.isFailure)
        assertTrue(runCatching { FoodCatalog.parse(ByteArray(CATALOG_MAX_BYTES + 1)) }.isFailure)
    }

    @Test fun onlyReviewedConfirmedMatchingReferencesCanApplyAndCalendarOffsetConservative() {
        val seed = parse(data(entries = JSONArray()
            .put(entry("test-24hours").put("min_days", 1).put("max_days", 1).put("suggested_days", 1))
            .put(entry("test-same-day").put("min_days", 0).put("max_days", 0).put("suggested_days", 0))
            .put(entry("test-range").put("min_days", 3).put("max_days", 5).put("suggested_days", 3))))
        val server = parse(data(2, JSONArray().put(entry("test-24hours")
            .put("min_days", 3650).put("max_days", 3650).put("suggested_days", 3650))))
        val refs = FoodCatalogRepository.References(seed, server)
        val reviewed = refs.view(false)
        val unverified = refs.view(true)
        assertFalse(unverified.reviewedForApplication)
        assertNull(unverified.applicationCandidate("test-24hours", "测试食材", true, true))
        assertNull(reviewed.applicationCandidate("test-24hours", "测试食材", false, true)) // printed label
        assertNull(reviewed.applicationCandidate("test-24hours", "测试食材", true, false)) // no confirmation
        assertNull(reviewed.applicationCandidate("test-24hours", "其他食品", true, true))
        assertEquals(0, reviewed.applicationCandidate("test-24hours", "测试食材", true, true)?.referenceReminderDays)
        assertEquals(0, reviewed.applicationCandidate("test-same-day", "测试食材", true, true)?.referenceReminderDays)
        assertEquals(2, reviewed.applicationCandidate("test-range", "测试食材", true, true)?.referenceReminderDays)
        val note = "my own note\n储存参考提醒（非包装有效期）：example"
        assertTrue(FoodCatalog.hasReferenceReminder(note, "0"))
        assertTrue(FoodCatalog.hasReferenceReminder("Storage reference reminder (not package expiry): example", ""))
        assertFalse(FoodCatalog.hasReferenceReminder(note, "1780000000000"))
        assertFalse(FoodCatalog.hasReferenceReminder("ordinary note", "0"))
    }

    @Test fun shippedReviewedSeedUsesSameParserAndExactChineseSelection() {
        val candidates = listOf(File("src/main/assets/food_catalog_v1.json"),
            File("app/src/main/assets/food_catalog_v1.json"))
        val seedFile = candidates.firstOrNull { it.isFile } ?: error("Bundled reference missing")
        val seed = seedFile.inputStream().use(FoodCatalog::readBounded).let(FoodCatalog::parse)
        assertEquals(1, seed.schemaVersion)
        assertTrue(seed.entries.size >= 50)
        assertEquals(seed.entries.size, seed.entries.map { it.id }.distinct().size)
        assertTrue(seed.suggest("牛肉").map { it.storageMethod }.distinct().size >= 2)
        assertTrue(seed.suggest("牛肉味糖果").isEmpty())
        assertTrue(seed.entries.all { it.suggestedDays == it.minDays })
    }

    @Test fun HTTPSOriginValidationAndCacheIsolationInvalidFallbackAndNoRollback() {
        val origin = CatalogOrigin.parse("https://sync.example.com:8443/")!!
        assertEquals("https://sync.example.com:8443/", origin.toString())
        val other = CatalogOrigin.parse("https://other.example.com")!!
        for (bad in listOf("http://sync.example.com", "https://user:token@sync.example.com/",
            "https://sync.example.com/v1", "https://sync.example.com/?token=abc", "https://sync.example.com/#foo")) {
            assertNull(CatalogOrigin.parse(bad))
        }
        val dir = temp.newFolder()
        val cache = CatalogCache(dir)
        val seed = parse(data())
        assertEquals(seed, cache.load(origin, seed))
        val v2 = data(2).toString().toByteArray()
        val installed = cache.install(origin, v2, seed)
        assertEquals("2026-12-26.2", installed.datasetVersion)
        assertEquals(installed, CatalogCache(dir).load(origin, seed)) // process restart
        assertEquals(seed, cache.load(other, seed))
        assertEquals(installed, cache.install(origin, v2, seed)) // same content/version idempotent
        assertTrue(runCatching { cache.install(origin, data().toString().toByteArray(), seed) }.isFailure)
        assertTrue(runCatching { cache.install(origin, data(2, JSONArray().put(entry("different"))).toString().toByteArray(), seed) }.isFailure)
        assertTrue(runCatching { cache.install(origin, byteArrayOf(0x28), seed) }.isFailure)
        assertEquals(installed, cache.load(origin, seed))
        val v10 = parse(data(10))
        assertTrue(v10.version > installed.version)
        assertEquals(v10, cache.load(origin, v10)) // newer bundled data wins
        dir.listFiles()!!.single().writeText("invalid")
        assertEquals(seed, cache.load(origin, seed))
    }
}
