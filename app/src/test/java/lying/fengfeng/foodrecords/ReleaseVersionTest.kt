// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords

import lying.fengfeng.foodrecords.updates.ReleaseVersion
import org.junit.Assert.*
import org.junit.Test
class ReleaseVersionTest {
    @Test fun numericOrderingAndPrereleases() {
        fun v(s: String) = ReleaseVersion.parse(s)!!
        assertTrue(v("v2.2.11") > v("2.2.10"))
        assertTrue(v("2.10.1") > v("2.9.20"))
        assertTrue(v("2.2.11-beta.10") > v("2.2.11-beta.2"))
        assertTrue(v("2.2.11") > v("2.2.11-rc.1"))
        assertEquals(0, v("v2.2.11+build").compareTo(v("2.2.11")))
        assertNull(ReleaseVersion.parse("https://example.com"))
        assertNull(ReleaseVersion.parse("v2.2"))
    }
}
