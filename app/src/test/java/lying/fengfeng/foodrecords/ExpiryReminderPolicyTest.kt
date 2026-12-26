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
    @Test fun dailyGate() {
        assertFalse(ExpiryReminderPolicy.shouldCheck(today.atTime(9,59).atZone(zone), ""))
        assertTrue(ExpiryReminderPolicy.shouldCheck(today.atTime(10,0).atZone(zone), ""))
        assertFalse(ExpiryReminderPolicy.shouldCheck(today.atTime(10,0).atZone(zone), today.toString()))
    }
    @Test fun productKeys() {
        assertEquals(BarcodeCatalog.productKey("UPC_A", "012345678905"), BarcodeCatalog.productKey("EAN_13", "0012345678905"))
        assertNull(BarcodeCatalog.productKey("QR_CODE", "12345678"))
        assertNull(BarcodeCatalog.productKey("EAN_13", "not a barcode"))
        assertNotEquals(BarcodeCatalog.productKey("UPC_E", "12345678"), BarcodeCatalog.productKey("EAN_8", "12345678"))
    }
}
