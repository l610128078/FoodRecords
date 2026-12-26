// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.receipt

import java.text.Normalizer
import java.time.LocalDate
import kotlin.math.abs

/** Conservative receipt suggestions, not an authoritative invoice or food-date parser. */
object ReceiptParser {
    data class Item(val name: String, val amount: Int, val unit: String = "", val measuredQuantity: String = "")
    data class Receipt(val items: List<Item>, val purchaseDate: LocalDate?)

    private val nonItem = Regex(
        "^(?:合计|总计|小计|优惠|折扣|应收|应付|实收|实付|现金|找零|支付|微信|支付宝|银行卡|储值|余额|税额|税率|会员|收银|收款|交易|订单|单号|流水|门店|店号|地址|电话|服务热线|时间|日期|购物|谢谢|欢迎|商品名称|商品名|品名|数量|单价|金额|条码|扫描|二维码|小票|销货|发票|备注|打印|购物袋费|total|subtotal|tax|cash|change|payment|discount|receipt|date|time|cashier|card|qty|item(?:s)?\\s+price)(?:[\\s:：]|[^a-zA-Z]|$)",
        RegexOption.IGNORE_CASE
    )
    private val datePattern = Regex("(?<!\\d)(20\\d{2})\\s*[-/.年]\\s*(\\d{1,2})\\s*[-/.月]\\s*(\\d{1,2})日?(?!\\d)")
    private val forbiddenDate = Regex("生产日期|保质期|有效期|到期|失效|expiry|expiration|manufactur", RegexOption.IGNORE_CASE)
    private val money = Regex("^[¥￥]?(\\d{1,8}(?:\\.\\d{1,3})?)$")
    private val nameChar = Regex("[\\p{L}]")
    private val explicit = Regex("(?i)(?<![\\d.])(\\d{1,5}(?:\\.\\d{1,3})?)\\s*(kg|千克|公斤|斤|克|g|ml|毫升|升|l|件|个|袋|盒|瓶|包|份|支|罐|桶|条|扎|只|颗)(?=\\s|$)")
    private val countUnits = setOf("件","个","袋","盒","瓶","包","份","支","罐","桶","条","扎","只","颗")
    private val trailingNumbers = Regex("(?:\\s+[¥￥]?\\d{1,8}(?:\\.\\d{1,3})?){1,4}$")
    private val prefixedBarcode = Regex("^\\d{6,18}\\s+")
    private val prefixCount = Regex("(?i)^(\\d{1,5})\\s*[x×*]\\s+")

    fun parse(text: String): Receipt {
        val lines = text.take(60_000).lineSequence().take(1000).map {
            Normalizer.normalize(it, Normalizer.Form.NFKC).replace(Regex("[\\t\\u00a0]+"), " ").trim()
        }.filter { it.isNotBlank() }.toList()
        var date: LocalDate? = null
        var quantityFirst: Boolean? = null
        val items = mutableListOf<Item>()
        for (line in lines) {
            val dateMatch = datePattern.find(line)
            if (dateMatch != null) {
                if (date == null && !forbiddenDate.containsMatchIn(line)) {
                    val (y, m, d) = dateMatch.destructured
                    date = runCatching { LocalDate.of(y.toInt(), m.toInt(), d.toInt()) }.getOrNull()
                }
                continue
            }
            if ("数量" in line && "单价" in line && ("金额" in line || "小计" in line)) {
                quantityFirst = line.indexOf("数量") < line.indexOf("单价")
            }
            parseLine(line, quantityFirst)?.let {
                if (items.size < 200) items.add(it)
            }
        }
        return Receipt(items, date)
    }

    private fun parseLine(input: String, quantityFirst: Boolean?): Item? {
        if (input.length > 300 || nonItem.containsMatchIn(input) || forbiddenDate.containsMatchIn(input)) return null
        var line = input.replace(prefixedBarcode, "")
        val prefix = prefixCount.find(line)
        val prefixAmount = prefix?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..99999 }
        if (prefix != null) line = line.substring(prefix.range.last + 1)
        // A standalone name may be store metadata; only propose lines with numeric amount data.
        val tail = trailingNumbers.find(line) ?: return null
        var name = line.substring(0, tail.range.first).trim()
        if (name.isBlank()) return null
        val nums = tail.value.trim().split(Regex("\\s+")).mapNotNull { money.matchEntire(it)?.groupValues?.get(1)?.toDoubleOrNull() }
        if (nums.isEmpty()) return null
        var amount = prefixAmount ?: 1
        var unit = ""
        var measured = ""
        val quantity = explicit.findAll(name).lastOrNull()?.takeIf { it.range.last == name.lastIndex && it.range.first > 0 && name[it.range.first - 1].isWhitespace() }
        if (quantity != null) {
            val number = quantity.groupValues[1]
            unit = quantity.groupValues[2]
            name = name.substring(0, quantity.range.first).trim()
            val count = number.toIntOrNull()?.takeIf { it in 1..99999 }
            if (unit in countUnits && count != null) amount = count
            else {
                // Integer-only stock model: preserve the printed measurement in notes.
                measured = number + unit
                amount = 1
            }
        } else if (prefixAmount == null && nums.size >= 3) {
            // Infer only when unit price × quantity agrees with line total and the
            // header identifies column order, otherwise require a user correction.
            val columns = nums.takeLast(3)
            val q = when (quantityFirst) {
                true -> columns[0]
                false -> columns[1]
                null -> null
            }
            val price = when (quantityFirst) {
                true -> columns[1]
                false -> columns[0]
                null -> null
            }
            if (q != null && price != null && q in 0.001..99999.0 && abs(q * price - columns[2]) < 0.04) {
                if (q % 1 == 0.0) amount = q.toInt() else measured = q.toString()
            }
        }
        name = name.trim(' ', '-', ':', '：', '*', '·')
        if (name.isBlank() || name.length > 160 || !nameChar.containsMatchIn(name) || nonItem.containsMatchIn(name)) return null
        return Item(name, amount, unit, measured)
    }
}
