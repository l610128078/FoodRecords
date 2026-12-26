// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.backup

import com.github.doyaaaaaken.kotlincsv.dsl.csvReader
import lying.fengfeng.foodrecords.entities.FoodInfo
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Base64

/** Validate the entire upstream-compatible nine-column GBK CSV before any inventory write. */
object CsvBackup {
    const val MAX_FILE_BYTES = 32 * 1024 * 1024
    private const val MAX_PHOTO_BYTES = 5 * 1024 * 1024
    private const val MAX_ROWS = 5000
    private val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    data class Entry(val food: FoodInfo, val photo: ByteArray?)

    fun read(input: InputStream): List<Entry> {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            require(bytes.size() + n <= MAX_FILE_BYTES)
            bytes.write(buffer, 0, n)
        }
        return csvReader { charset = "GBK" }.open(ByteArrayInputStream(bytes.toByteArray())) {
            validate(readAllAsSequence())
        }
    }

    fun validate(rows: Sequence<List<String>>): List<Entry> {
        val seen = mutableSetOf<String>()
        return rows.mapIndexed { index, line ->
            require(index < MAX_ROWS && line.size == 9)
            val id = line[0]
            require(uuid.matches(id) && seen.add(id))
            require(line[1].isNotBlank() && line[1].length <= 1000)
            require(line[2].length <= 1000 && line[6].length <= 10000)
            // Stored dates are epoch milliseconds, with 0 representing an absent value.
            val production = line[3].ifBlank { "0" }.toLongOrNull()?.takeIf { it in 0..253402300799999L }
            val expiration = line[5].ifBlank { "0" }.toLongOrNull()?.takeIf { it in 0..253402300799999L }
            val shelf = line[4].ifBlank { if ((expiration ?: 0L) > 0) "0" else "" }.toLongOrNull()?.takeIf { it in 0..365000 }
            val amount = line[7].toIntOrNull()?.takeIf { it >= 0 }
            require(production != null && expiration != null && shelf != null && amount != null)
            require(expiration > 0 || production > 0)
            val image = line[8].takeUnless { it.isBlank() || it == "null" }?.let { encoded ->
                require(encoded.length <= ((MAX_PHOTO_BYTES + 2L) / 3L) * 4L)
                Base64.getDecoder().decode(encoded).also { require(it.size <= MAX_PHOTO_BYTES) }
            }
            Entry(FoodInfo(line[1], production.toString(), line[2], shelf.toString(),
                expiration.toString(), id, amount, line[6]), image)
        }.toList()
    }
}
