package lying.fengfeng.foodrecords.notification

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

object ExpiryReminderPolicy {
    fun daysUntilExpiry(production: String, shelfLife: String, expiration: String,
                        today: LocalDate, zone: ZoneId): Long? {
        fun date(value: String): LocalDate? = value.toLongOrNull()?.takeIf { it > 0 }
            ?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        val expiry = date(expiration) ?: if (expiration == "0" || expiration.isBlank()) {
            val days = shelfLife.toLongOrNull()?.takeIf { it in 0..365000 } ?: return null
            date(production)?.plusDays(days)
        } else null
        return expiry?.let { ChronoUnit.DAYS.between(today, it) }
    }

    fun shouldCheck(now: ZonedDateTime, lastDay: String): Boolean =
        now.hour >= 10 && now.toLocalDate().toString() != lastDay
}
