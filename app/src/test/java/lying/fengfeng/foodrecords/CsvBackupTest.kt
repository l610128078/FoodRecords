// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords

import lying.fengfeng.foodrecords.backup.CsvBackup
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.charset.Charset

class CsvBackupTest {
    private val id = "a1b2c3d4-1234-4321-1234-123456789abc"
    private val row = listOf(id, "牛奶", "乳制品", "1700000000000", "3", "0", "备注", "2", "AQID")

    @Test fun upstreamGbkCsvWithImageRoundTrips() {
        val entries = CsvBackup.read(ByteArrayInputStream(row.joinToString(",").toByteArray(Charset.forName("GBK"))))
        assertEquals(1, entries.size)
        assertEquals("牛奶", entries.single().food.foodName)
        assertEquals(2, entries.single().food.amount)
        assertEquals(id, entries.single().food.uuid)
        assertArrayEquals(byteArrayOf(1,2,3), entries.single().photo)
    }

    @Test fun malformedAndTraversalRowsRejectedBeforeAnyWrites() {
        val invalid = listOf(
            row.dropLast(1), row.toMutableList().apply { this[0] = "../shared_prefs/evil" },
            row.toMutableList().apply { this[7] = "not a number" },
            row.toMutableList().apply { this[5] = "invalid" },
            row.toMutableList().apply { this[8] = "!" }
        )
        for (bad in invalid)
            assertThrows(IllegalArgumentException::class.java) { CsvBackup.validate(sequenceOf(row, bad)) }
        assertThrows(IllegalArgumentException::class.java) { CsvBackup.validate(sequenceOf(row, row)) }
    }
}
