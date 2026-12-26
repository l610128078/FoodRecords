// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords

import lying.fengfeng.foodrecords.updates.GitHubUpdates
import lying.fengfeng.foodrecords.updates.ReleaseVersion
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GitHubUpdatesTest {
    private fun release(tag: String, draft: Boolean = false, pre: Boolean = false,
                        asset: String? = "FoodRecords-${tag.removePrefix("v")}.apk",
                        state: String = "uploaded", size: Long = 42): JSONObject =
        JSONObject().put("tag_name", tag).put("draft", draft).put("prerelease", pre)
            .put("assets", JSONArray().apply {
                asset?.let { put(JSONObject().put("name", it).put("state", state).put("size", size)) }
            })

    @Test fun latestPublishedForkReleaseForSelectedChannel() {
        val releases = JSONArray()
            .put(release("v2.2.11-beta.10", pre = true))
            .put(release("v2.2.10"))
            .put(release("v2.2.11-beta.2", pre = true))
            .put(release("v3.0.0", draft = true))
            .put(release("v4.0.0", asset = null))
            .put(release("v5.0.0", asset = "upstream.apk"))
            .put(release("v6.0.0", state = "starter"))
            .put(release("v7.0.0", size = 0))
            .put(release("invalid"))
        assertEquals("v2.2.10", GitHubUpdates.selectLatest(releases, false)?.tag)
        val beta = GitHubUpdates.selectLatest(releases, true)!!
        assertEquals("v2.2.11-beta.10", beta.tag)
        assertTrue(GitHubUpdates.isNewer(beta, ReleaseVersion.parse("2.2.11-beta.2")!!))
        assertFalse(GitHubUpdates.isNewer(beta, ReleaseVersion.parse("2.2.11-beta.10")!!))
        assertFalse(GitHubUpdates.isNewer(beta, ReleaseVersion.parse("2.2.11")!!))
        assertNull(GitHubUpdates.selectLatest(JSONArray().put(release("v9.0.0", draft = true)), true))
        assertEquals("v2.2.11", GitHubUpdates.selectLatest(releases.put(release("v2.2.11")), true)?.tag)
    }

    @Test fun prereleaseSuffixIsNotStableEvenIfGitHubFlagMissing() {
        assertNull(GitHubUpdates.selectLatest(JSONArray().put(release("v2.2.11-beta.1")), false))
    }
}
