package lying.fengfeng.foodrecords

import lying.fengfeng.foodrecords.receipt.ReceiptParser
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class ReceiptParserTest {
    @Test fun chineseReceiptWithHeader() {
        val r = ReceiptParser.parse("""
            某某超市
            交易时间：2026-12-26 18:30
            商品名称 数量 单价 金额
            6901234567890 纯牛奶 2 5.00 10.00
            鲜鸡蛋 1 12.80 12.80
            香蕉 0.678kg 7.99 5.42
            饼干 3袋 2.50 7.50
            合计 35.72
            优惠 1.00
            实付 34.72
            微信支付 34.72
            会员 123456789
            欢迎下次光临
        """.trimIndent())
        assertEquals(LocalDate.of(2026, 12, 26), r.purchaseDate)
        assertEquals(listOf("纯牛奶", "鲜鸡蛋", "香蕉", "饼干"), r.items.map { it.name })
        assertEquals(listOf(2, 1, 1, 3), r.items.map { it.amount })
        assertEquals("0.678kg", r.items[2].measuredQuantity)
        assertEquals("袋", r.items[3].unit)
    }
    @Test fun reversedColumnsAndConservativeInference() {
        val r = ReceiptParser.parse("""
            品名 单价 数量 金额
            苹果 3.00 2 6.00
            白菜 2.30 0.5 1.15
            牛奶 5.00 3 14.00
            2 x 鸡蛋 5.00
        """.trimIndent())
        assertEquals(listOf(2, 1, 1, 2), r.items.map { it.amount })
        assertEquals("0.5", r.items[1].measuredQuantity)
        assertNull(r.purchaseDate)
        assertEquals(1, ReceiptParser.parse("苹果 5.00 2 10.00").items.single().amount)
    }
    @Test fun paymentAndDateMetadataAreNotItems() {
        val r = ReceiptParser.parse("""
            生产日期：2026-12-20
            保质期至 2027-01-01
            日期：2026年2月30日
            打印时间 2026/12/26
            会员卡号：1234567890
            收银员 111
            收款 20.00
            条码 6901234567890
            6901234567890
            12.00
            subtotal 12.00
            Total 12.00
            谢谢惠顾
            面包 12.00
        """.trimIndent())
        assertEquals(LocalDate.of(2026, 12, 26), r.purchaseDate)
        assertEquals(listOf("面包"), r.items.map { it.name })
    }
    @Test fun fullWidthAndSizeAreConservative() {
        val r = ReceiptParser.parse("交易：２０２６．１２．２５\n酸奶 ２盒 ３．００ ６．００\n纯牛奶250ml 6.00")
        assertEquals(LocalDate.of(2026,12,25), r.purchaseDate)
        assertEquals(2, r.items[0].amount)
        assertEquals("纯牛奶250ml", r.items[1].name)
        assertEquals(1, r.items[1].amount)
    }
}
