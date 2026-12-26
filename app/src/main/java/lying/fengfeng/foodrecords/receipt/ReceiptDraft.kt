// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.receipt

import lying.fengfeng.foodrecords.notification.ExpiryReminderPolicy
import lying.fengfeng.foodrecords.entities.FoodInfo
import lying.fengfeng.foodrecords.sync.validId
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

internal data class Draft(
    val id: String = UUID.randomUUID().toString(),
    val selected: Boolean = true,
    val name: String = "",
    val amount: String = "1",
    val unit: String = "",
    val category: String = "",
    val expiry: String = "",
    val measurement: String = ""
)

internal fun parsedDate(value: String): LocalDate? =
    runCatching { LocalDate.parse(value.trim()) }.getOrNull()?.takeIf { it.year in 1970..9999 }

internal fun Draft.expiryMillis(zone: ZoneId): Long? =
    parsedDate(expiry)?.let { ExpiryReminderPolicy.localDateMillis(it, zone) }
        ?.takeIf { it in 1..253402300799999L }

internal fun Draft.isValid(zone: ZoneId = ZoneId.systemDefault()): Boolean =
    name.trim().isNotEmpty() && name.length <= 160 &&
        amount.toIntOrNull()?.let { it in 1..99999 } == true &&
        unit.length <= 40 && category.length <= 100 && measurement.length <= 40 &&
        expiryMillis(zone) != null

private val likelyNonFood = Regex("^(?:洗衣液|洗衣粉|洗洁精|垃圾袋|卫生纸|卷纸|纸巾|牙膏|牙刷|香皂|洗发水|沐浴露|洁厕剂|口罩|塑料袋|cleaning cloth|toothpaste|toothbrush|dish soap|laundry detergent)", RegexOption.IGNORE_CASE)

/** Identical OCR suggestions may be duplicate detections or real repeated purchases.
 * Keep them and likely non-food products visible, but require explicit selection.
 */
internal fun candidateDrafts(items: List<ReceiptParser.Item>): List<Draft> {
    val seen = mutableSetOf<ReceiptParser.Item>()
    return items.map { Draft(selected = seen.add(it) && !likelyNonFood.containsMatchIn(it.name), name = it.name,
        amount = it.amount.toString(), unit = it.unit, measurement = it.measuredQuantity) }
}

internal fun validateBatch(drafts: List<Draft>, purchaseDate: String, zone: ZoneId): List<Draft> {
    val selected = drafts.filter { it.selected }
    require(selected.isNotEmpty() && selected.size <= 200)
    require(selected.map { it.id }.distinct().size == selected.size)
    require(purchaseDate.isBlank() || parsedDate(purchaseDate) != null)
    require(selected.all { it.isValid(zone) })
    return selected
}

/** Recognition has no database side effects, whereas committed bulk save must finish. */
internal enum class ReceiptPhase {
    IDLE, RECOGNIZING, SAVING;
    val canDismiss: Boolean get() = this != SAVING
    val busy: Boolean get() = this != IDLE
}


/** Final receipt field validation at the inventory boundary, independent of the OCR/UI. */
internal fun validateReceiptFood(food: FoodInfo, sharedInventory: Boolean) {
    val maxExpiry = if (sharedInventory) 9_999_999_999_999L else 253_402_300_799_999L
    val expiry = food.expirationDate.toLongOrNull()
    require(expiry != null && expiry in 1..maxExpiry && expiry.toString() == food.expirationDate)
    require(food.productionDate == "0" && food.shelfLife == "0" && validId(food.uuid))
    require(food.amount in 1..99999 && food.foodName.isNotBlank())
    listOf(food.foodName to 160, food.foodType to 100, food.tips to 4000).forEach { (value, max) ->
        require(value.length <= max && !value.contains('\u0000') && Charsets.UTF_8.newEncoder().canEncode(value))
    }
}
