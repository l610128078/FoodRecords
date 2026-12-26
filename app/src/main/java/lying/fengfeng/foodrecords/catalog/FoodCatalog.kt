// Added in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.catalog

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.text.Normalizer
import java.time.LocalDate
import java.util.Locale

const val CATALOG_MAX_BYTES = 256 * 1024

/** A versioned, curated storage reference, never a manufactured expiry date. */
data class FoodCatalogEntry(
    val id: String,
    val name: String,
    val aliases: List<String>,
    val category: String,
    val storageMethod: String,
    val temperature: String,
    val conditions: String,
    val minDays: Int,
    val maxDays: Int,
    val suggestedDays: Int,
    val evidenceUrl: String,
    val notes: String
) {
    /**
     * FoodRecords uses calendar dates and considers the expiry date inclusive.
     * A source's N-day window must not be extended to the following midnight:
     * choose an earlier reminder date, including same day for a 24-hour limit.
     * This is advisory only and never asserts safety through end of day.
     */
    val referenceReminderDays: Int get() = (suggestedDays - 1).coerceAtLeast(0)
}

data class CatalogVersion(val date: LocalDate, val revision: Int) : Comparable<CatalogVersion> {
    override fun compareTo(other: CatalogVersion): Int =
        date.compareTo(other.date).takeIf { it != 0 } ?: revision.compareTo(other.revision)

    companion object {
        fun parse(value: String): CatalogVersion {
            val parts = Regex("(\\d{4}-\\d{2}-\\d{2})\\.([1-9][0-9]{0,5})").matchEntire(value)
                ?: throw IllegalArgumentException("Invalid dataset version")
            return CatalogVersion(LocalDate.parse(parts.groupValues[1]), parts.groupValues[2].toInt())
        }
    }
}

data class FoodCatalogSnapshot(
    val schemaVersion: Int,
    val datasetVersion: String,
    val version: CatalogVersion,
    val updatedDate: LocalDate,
    val disclaimer: String,
    val entries: List<FoodCatalogEntry>
) {
    private val byAlias: Map<String, List<FoodCatalogEntry>> = buildMap {
        val index = mutableMapOf<String, MutableList<FoodCatalogEntry>>()
        this@FoodCatalogSnapshot.entries.forEach { entry ->
            (entry.aliases + entry.name).map(FoodCatalog::normalize).distinct().forEach { alias ->
                index.getOrPut(alias) { mutableListOf() }.add(entry)
            }
        }
        index.forEach { (key, value) -> put(key, value.toList()) }
    }

    /** Exact aliases only; no substring, fuzzy, visual or barcode guessing. */
    fun suggest(query: String): List<FoodCatalogEntry> =
        if (query.length !in 1..120) emptyList()
        else byAlias[FoodCatalog.normalize(query)].orEmpty()
}

/** A reviewed seed can return confirmed reminder choices. Unverified server data never can. */
data class CatalogReferenceView(val snapshot: FoodCatalogSnapshot, val reviewedForApplication: Boolean) {
    fun applicationCandidate(entryId: String?, recordName: String, allowApply: Boolean,
                             confirmed: Boolean): FoodCatalogEntry? {
        if (!reviewedForApplication || !allowApply || !confirmed || entryId == null) return null
        val entry = snapshot.entries.firstOrNull { it.id == entryId } ?: return null
        return entry.takeIf {
            recordName.isBlank() || (entry.aliases + entry.name).any { alias ->
                FoodCatalog.normalize(alias) == FoodCatalog.normalize(recordName)
            }
        }
    }
}

object FoodCatalog {
    private val idPattern = Regex("[a-z0-9]+(?:-[a-z0-9]+)*")
    private val storageMethods = setOf("refrigerated", "frozen", "room_temperature")

    fun hasReferenceReminder(notes: String, actualExpiration: String): Boolean =
        (actualExpiration.isBlank() || actualExpiration == "0") &&
            notes.lineSequence().any {
                it.startsWith("储存参考提醒（非包装有效期）：") ||
                    it.startsWith("Storage reference reminder (not package expiry):")
            }

    fun normalize(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .filterNot { it.isWhitespace() || Character.isSpaceChar(it) }
        .lowercase(Locale.ROOT)

    /** Bounded stream read; never buffer a second unbounded response. */
    fun readBounded(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count == -1) break
            require(count > 0 && output.size() + count <= CATALOG_MAX_BYTES) { "Catalog exceeds size limit" }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    fun parse(bytes: ByteArray): FoodCatalogSnapshot {
        require(bytes.isNotEmpty() && bytes.size <= CATALOG_MAX_BYTES) { "Invalid catalog size" }
        val text = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
        val tokener = JSONTokener(text)
        val root = tokener.nextValue() as? JSONObject ?: throw IllegalArgumentException("Invalid snapshot object")
        require(tokener.nextClean() == '\u0000') { "Trailing catalog data" }
        val schema = root.integer("schema_version")
        require(schema == 1) { "Unsupported catalog schema" }
        val versionText = root.text("dataset_version", 24)
        val version = CatalogVersion.parse(versionText)
        val updated = LocalDate.parse(root.text("updated_date", 10))
        require(updated == version.date) { "Version and update date mismatch" }
        val disclaimer = root.text("disclaimer", 800)
        val array = root.get("entries") as? JSONArray ?: throw IllegalArgumentException("Invalid entries")
        require(array.length() in 1..500) { "Invalid catalog row count" }
        val ids = HashSet<String>()
        val entries = (0 until array.length()).map { index ->
            val item = array.get(index) as? JSONObject ?: throw IllegalArgumentException("Invalid entry")
            val id = item.text("id", 100)
            require(idPattern.matches(id) && ids.add(id)) { "Invalid or duplicate entry ID" }
            val name = item.text("name", 100)
            val aliasesJson = item.get("aliases") as? JSONArray ?: throw IllegalArgumentException("Invalid aliases")
            require(aliasesJson.length() in 0..30)
            val aliases = (0 until aliasesJson.length()).map { i ->
                val alias = aliasesJson.get(i) as? String ?: throw IllegalArgumentException("Invalid alias")
                cleanText(alias, 100)
            }
            val category = item.text("category", 100)
            val method = item.text("storage_method", 32)
            require(method in storageMethods)
            val temperature = item.text("temperature", 120)
            val conditions = item.text("conditions", 240)
            val min = item.integer("min_days")
            val max = item.integer("max_days")
            val suggested = item.integer("suggested_days")
            require(min in 0..3650 && max in min..3650 && suggested == min) { "Invalid range" }
            val evidence = item.text("evidence_url", 500)
            require(isAuthoritativeEvidenceUrl(evidence)) { "Invalid evidence URL" }
            FoodCatalogEntry(id, name, aliases, category, method, temperature, conditions,
                min, max, suggested, evidence, item.text("notes", 700))
        }
        return FoodCatalogSnapshot(schema, versionText, version, updated, disclaimer, entries)
    }

    private fun JSONObject.text(name: String, max: Int): String =
        cleanText(get(name) as? String ?: throw IllegalArgumentException("Invalid text"), max)

    private fun cleanText(value: String, max: Int): String {
        require(value.isNotBlank() && value.length <= max &&
            value.none { Character.isISOControl(it) && it != '\n' && it != '\t' }) { "Invalid text" }
        return value
    }

    private fun JSONObject.integer(name: String): Int = when (val n = get(name)) {
        is Int -> n
        is Long -> n.takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }?.toInt()
            ?: throw IllegalArgumentException("Integer overflow")
        else -> throw IllegalArgumentException("Invalid integer")
    }

    /** Only URLs to known food-safety agencies / Chinese government sources can be opened. */
    fun isAuthoritativeEvidenceUrl(value: String): Boolean = runCatching {
        val uri = URI(value)
        val host = uri.host?.lowercase(Locale.ROOT) ?: return@runCatching false
        val official = host == "foodsafety.gov" || host.endsWith(".foodsafety.gov") ||
            host == "fda.gov" || host.endsWith(".fda.gov") ||
            host == "usda.gov" || host.endsWith(".usda.gov") ||
            host == "cdc.gov" || host.endsWith(".cdc.gov") ||
            host == "gov.cn" || host.endsWith(".gov.cn")
        uri.scheme == "https" && uri.rawUserInfo == null && uri.port in setOf(-1, 443) &&
            uri.rawAuthority != null && official && uri.rawPath?.startsWith("/") == true
    }.getOrDefault(false)
}
