// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.utils

import lying.fengfeng.foodrecords.entities.FoodInfo
import lying.fengfeng.foodrecords.notification.ExpiryReminderPolicy
import lying.fengfeng.foodrecords.repository.AppRepo
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

object DateUtil {
    fun dateWithFormat(date: Long, format: String): String {
        if (date <= 0) return ""
        return SimpleDateFormat(format, Locale.getDefault()).format(date)
    }

    fun dateTimeStamp(dateString: String): Long = validateDateFormat(dateString).toLong()

    fun todayMillis(): Long = ExpiryReminderPolicy.localDateMillis(LocalDate.now(), ZoneId.systemDefault())

    fun pickerTodayMillis(): Long = ExpiryReminderPolicy.pickerDateMillis(LocalDate.now())

    fun pickerDateWithFormat(pickerMillis: Long, format: String): String =
        dateWithFormat(ExpiryReminderPolicy.pickerToStoredMillis(pickerMillis, ZoneId.systemDefault()), format)

    fun getRemainingDays(foodInfo: FoodInfo): Pair<Int, Boolean> =
        ExpiryReminderPolicy.inclusiveRemaining(ExpiryReminderPolicy.daysUntilExpiry(
            foodInfo.productionDate, foodInfo.shelfLife, foodInfo.expirationDate,
            LocalDate.now(), ZoneId.systemDefault()))

    fun getExpirationDate(foodInfo: FoodInfo): String {
        val zone = ZoneId.systemDefault()
        val expiry = ExpiryReminderPolicy.expiryDate(foodInfo.productionDate, foodInfo.shelfLife,
            foodInfo.expirationDate, zone) ?: return ""
        return dateWithFormat(ExpiryReminderPolicy.localDateMillis(expiry, zone), AppRepo.getDateFormat())
    }

    fun validateDateFormat(date: String): String {
        if (date.isBlank()) return "0"
        val format = SimpleDateFormat(AppRepo.getDateFormat(), Locale.getDefault()).apply { isLenient = false }
        val position = ParsePosition(0)
        val parsed = format.parse(date, position)
        return if (parsed != null && position.index == date.length) parsed.time.toString() else "0"
    }
}
