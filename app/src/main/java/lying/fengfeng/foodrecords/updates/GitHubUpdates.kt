// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.updates

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.IOException
import java.util.concurrent.TimeUnit

object GitHubUpdates {
    const val RELEASES = "https://github.com/l610128078/FoodRecords/releases"
    private const val API = "https://api.github.com/repos/l610128078/FoodRecords/releases?per_page=30"
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    data class Release(val tag: String, val version: ReleaseVersion, val notes: String, val beta: Boolean) {
        // Tag already passed the strict version parser; no URL from remote JSON is trusted.
        val page: String get() = "$RELEASES/tag/${android.net.Uri.encode(tag)}"
    }

    fun latest(includeBeta: Boolean): Release? {
        val request = Request.Builder().url(API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "FoodRecords-UpdateChecker")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("GitHub HTTP ${response.code}")
            val body = response.body ?: throw IOException("Empty GitHub response")
            val source = body.source()
            val cap = 4L * 1024 * 1024
            if (source.request(cap + 1)) throw IOException("GitHub response too large")
            val json = JSONArray(source.readUtf8())
            return selectLatest(json, includeBeta)
        }
    }

    /** Strictly select only published, uploaded, nonempty fork APKs matching their tag. */
    fun selectLatest(json: JSONArray, includeBeta: Boolean): Release? =
        (0 until json.length()).mapNotNull { index ->
            val item = json.optJSONObject(index) ?: return@mapNotNull null
            if (item.optBoolean("draft", true)) return@mapNotNull null
            val tag = item.optString("tag_name")
            val version = ReleaseVersion.parse(tag) ?: return@mapNotNull null
            val beta = item.optBoolean("prerelease", false) || version.pre.isNotEmpty()
            if (beta && !includeBeta) return@mapNotNull null
            val expectedAsset = "FoodRecords-${tag.removePrefix("v")}.apk"
            val assets = item.optJSONArray("assets") ?: return@mapNotNull null
            if ((0 until assets.length()).none { n ->
                val asset = assets.optJSONObject(n) ?: return@none false
                asset.optString("name") == expectedAsset &&
                    asset.optString("state") == "uploaded" && asset.optLong("size", 0) > 0
            }) return@mapNotNull null
            Release(tag, version, item.optString("body").take(1000), beta)
        }.maxByOrNull { it.version }

    fun isNewer(release: Release, installed: ReleaseVersion): Boolean = release.version > installed

}
