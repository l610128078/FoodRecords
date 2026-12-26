// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.notification

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

object ExpiryReminderPolicy {
    fun expiryDate(production: String, shelfLife: String, expiration: String, zone: ZoneId): LocalDate? {
        fun date(value: String): LocalDate? = value.toLongOrNull()?.takeIf { it in 1..253402300799999L }
            ?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        return date(expiration) ?: if (expiration == "0" || expiration.isBlank()) {
            val days = shelfLife.toLongOrNull()?.takeIf { it in 0..365000 } ?: return null
            date(production)?.plusDays(days)
        } else null
    }

    fun daysUntilExpiry(production: String, shelfLife: String, expiration: String,
                        today: LocalDate, zone: ZoneId): Long? =
        expiryDate(production, shelfLife, expiration, zone)?.let { ChronoUnit.DAYS.between(today, it) }

    /** The expiry date itself is still valid (one inclusive day). */
    fun inclusiveRemaining(daysUntilExpiry: Long?): Pair<Int, Boolean> {
        val days = daysUntilExpiry ?: return Pair(0, false)
        val inclusive = (days + 1).coerceIn(-Int.MAX_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
        return if (inclusive > 0) Pair(inclusive, false) else Pair(-inclusive, true)
    }

    fun localDateMillis(date: LocalDate, zone: ZoneId): Long =
        date.atStartOfDay(zone).toInstant().toEpochMilli()

    /** Compose DatePicker encodes calendar days at UTC midnight, not local midnight. */
    fun pickerDateMillis(date: LocalDate): Long = localDateMillis(date, java.time.ZoneOffset.UTC)

    fun pickerToStoredMillis(pickerMillis: Long, zone: ZoneId): Long =
        localDateMillis(Instant.ofEpochMilli(pickerMillis).atZone(java.time.ZoneOffset.UTC).toLocalDate(), zone)

    fun shouldCheck(now: ZonedDateTime): Boolean = now.hour >= 10

    /** Keys of items newly requiring notice relative to notices delivered today. */
    fun newKeys(eligibleKeys: Set<String>, notifiedKeys: Set<String>): Set<String> =
        eligibleKeys - notifiedKeys
}
