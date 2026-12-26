// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords

import lying.fengfeng.foodrecords.notification.ExpiryReminderPolicy
import lying.fengfeng.foodrecords.repository.BarcodeCatalog
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ExpiryReminderPolicyTest {
    private val zone = ZoneId.of("America/New_York")
    private val today = LocalDate.of(2026, 3, 8)
    private fun millis(day: LocalDate) = day.atStartOfDay(zone).toInstant().toEpochMilli().toString()
    @Test fun datesAreCalendarDaysAcrossDst() {
        assertEquals(1L, ExpiryReminderPolicy.daysUntilExpiry(millis(today), "1", "0", today, zone))
        assertEquals(0L, ExpiryReminderPolicy.daysUntilExpiry("0", "0", millis(today), today, zone))
        assertEquals(-1L, ExpiryReminderPolicy.daysUntilExpiry("0", "0", millis(today.minusDays(1)), today, zone))
        assertNull(ExpiryReminderPolicy.daysUntilExpiry("0", "", "0", today, zone))
        assertNull(ExpiryReminderPolicy.daysUntilExpiry("0", "", "invalid", today, zone))
    }
    @Test fun emptyMorningDoesNotConsumeLaterReminder() {
        assertFalse(ExpiryReminderPolicy.shouldCheck(today.atTime(9,59).atZone(zone)))
        assertTrue(ExpiryReminderPolicy.shouldCheck(today.atTime(10,0).atZone(zone)))
        val delivered = emptySet<String>()
        assertTrue(ExpiryReminderPolicy.newKeys(emptySet(), delivered).isEmpty())
        // Add an expiring-today item after empty morning check: it still alerts.
        assertEquals(setOf("a"), ExpiryReminderPolicy.newKeys(setOf("a"), delivered))
        val next = delivered + "a"
        assertTrue(ExpiryReminderPolicy.newKeys(setOf("a"), next).isEmpty())
        // Adding another item after the first alert is eligible, but repeated checks aren't.
        assertEquals(setOf("b"), ExpiryReminderPolicy.newKeys(setOf("a", "b"), next))
        assertTrue(ExpiryReminderPolicy.newKeys(setOf("b"), next + "b").isEmpty())
        assertEquals(setOf("a", "b"), ExpiryReminderPolicy.newKeys(setOf("a", "b"), emptySet()))
    }
    @Test fun calendarPickerAndUiMatchReminderAcrossZones() {
        for (z in listOf(ZoneId.of("Asia/Shanghai"), ZoneId.of("America/New_York"))) {
            val stored = ExpiryReminderPolicy.pickerToStoredMillis(ExpiryReminderPolicy.pickerDateMillis(today), z)
            assertEquals(ExpiryReminderPolicy.localDateMillis(today, z), stored)
            val days = ExpiryReminderPolicy.daysUntilExpiry("0", "0", stored.toString(), today, z)
            assertEquals(0L, days)
            assertEquals(Pair(1, false), ExpiryReminderPolicy.inclusiveRemaining(days))
            assertEquals(Pair(0, true), ExpiryReminderPolicy.inclusiveRemaining(-1L))
        }
        assertEquals(Pair(0, false), ExpiryReminderPolicy.inclusiveRemaining(null))
    }
    @Test fun productKeys() {
        assertEquals(BarcodeCatalog.productKey("UPC_A", "012345678905"), BarcodeCatalog.productKey("EAN_13", "0012345678905"))
        assertNull(BarcodeCatalog.productKey("QR_CODE", "12345678"))
        assertNull(BarcodeCatalog.productKey("EAN_13", "not a barcode"))
        assertNotEquals(BarcodeCatalog.productKey("UPC_E", "12345678"), BarcodeCatalog.productKey("EAN_8", "12345678"))
    }
}
