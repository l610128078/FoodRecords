// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.repository

import android.content.Context

/** An opt-in, device-local catalog. A barcode identifies a product, not its expiry date. */
object BarcodeCatalog {
    fun productKey(format: String?, value: String?): String? {
        val raw = value?.trim() ?: return null
        if (!raw.all { it in '0'..'9' }) return null
        return when (format) {
            "EAN_13" -> if (raw.length == 13) "GTIN:" + raw.padStart(14, '0') else null
            "UPC_A" -> if (raw.length == 12) "GTIN:" + raw.padStart(14, '0') else null
            "EAN_8" -> if (raw.length == 8) "GTIN:" + raw.padStart(14, '0') else null
            "UPC_E" -> if (raw.length == 8) "UPC_E:" + raw else null
            else -> null
        }
    }

    fun lookup(context: Context, key: String): String? =
        context.getSharedPreferences("local_barcode_catalog", Context.MODE_PRIVATE)
            .getString(key, null)

    fun remember(context: Context, key: String, name: String) {
        if (name.isBlank()) return
        context.getSharedPreferences("local_barcode_catalog", Context.MODE_PRIVATE)
            .edit().putString(key, name.trim()).apply()
    }
}
