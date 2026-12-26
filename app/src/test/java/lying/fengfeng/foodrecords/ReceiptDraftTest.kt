package lying.fengfeng.foodrecords

import lying.fengfeng.foodrecords.receipt.*
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

class ReceiptDraftTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    @Test fun recognitionCanBeDismissedButSavingCannot() {
        assertTrue(ReceiptPhase.IDLE.canDismiss)
        assertTrue(ReceiptPhase.RECOGNIZING.canDismiss)
        assertFalse(ReceiptPhase.SAVING.canDismiss)
        assertTrue(ReceiptPhase.RECOGNIZING.busy)
        assertTrue(ReceiptPhase.SAVING.busy)
    }
    @Test fun repeatedRowsNeedExplicitSelection() {
        val item = ReceiptParser.Item("方便面", 2, "袋")
        val rows = candidateDrafts(listOf(item, item, item.copy(amount = 3)))
        assertEquals(listOf(true, false, true), rows.map { it.selected })
        assertEquals(3, rows.map { it.id }.distinct().size)
    }
    @Test fun selectedRowsRequireConfirmedExpiryAndValidQuantity() {
        val row = Draft(name = "面包", amount = "2")
        assertFalse(row.isValid(zone))
        assertFalse(row.copy(expiry = "2026-02-30").isValid(zone))
        assertFalse(row.copy(expiry = "2026-12-31", amount = "1.5").isValid(zone))
        assertFalse(row.copy(expiry = "2026-12-31", amount = "0").isValid(zone))
        val valid = row.copy(expiry = "2026-12-31")
        assertTrue(valid.isValid(zone))
        assertEquals(valid.id, validateBatch(listOf(valid, row.copy(selected = false)), "2026-12-26", zone).single().id)
        assertThrows(IllegalArgumentException::class.java) { validateBatch(listOf(valid, valid), "", zone) }
        assertThrows(IllegalArgumentException::class.java) { validateBatch(listOf(valid), "2026-12-99", zone) }
        assertThrows(IllegalArgumentException::class.java) { validateBatch(listOf(row.copy(selected = false)), "", zone) }
    }
    @Test fun likelyNonFoodRemainsVisibleButUnselected() {
        val items = ReceiptParser.parse("牛奶 5.00\n洗衣液 29.00\n纸巾 2.50").items
        val drafts = candidateDrafts(items)
        assertEquals(listOf("牛奶", "洗衣液", "纸巾"), drafts.map { it.name })
        assertEquals(listOf(true, false, false), drafts.map { it.selected })
    }
    @Test fun receiptDateNeverBecomesExpiry() {
        val parsed = ReceiptParser.parse("交易时间 2026-12-26\n面包 5.00")
        val draft = candidateDrafts(parsed.items).single()
        assertEquals("", draft.expiry)
        assertNull(draft.expiryMillis(zone))
    }
}
