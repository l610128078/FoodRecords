// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.sync

import org.junit.Assert.*
import org.junit.Test

class FamilyProtocolTest {
    @Test fun httpsOriginOnly() {
        assertEquals("https://example.com", canonicalEndpoint("https://example.com/"))
        assertEquals("https://example.com:8443", canonicalEndpoint("https://example.com:8443"))
        for (invalid in listOf("http://example.com", "https://user@example.com", "https://@example.com", "https://example.com/foo", "https://example.com/foo/../",
            "https://example.com/?q=sensitive", "https://example.com/#secret")) {
            try { canonicalEndpoint(invalid); fail(invalid) } catch (_: IllegalArgumentException) {}
        }
    }
    @Test fun cacheScopeBindsOriginAndMember() {
        val user = MemberInfo("family", "family", "a", "name", "owner")
        val session = FamilySession("https://one.example", "token", user)
        assertNotEquals(session.storageId, session.copy(origin = "https://two.example").storageId)
        assertNotEquals(session.storageId, session.copy(member = user.copy(memberId = "b")).storageId)
        assertNotEquals(session.storageId, session.copy(member = user.copy(familyId = "other")).storageId)
        assertEquals(session.storageId, session.copy(token = "replacement").storageId)
    }
}
