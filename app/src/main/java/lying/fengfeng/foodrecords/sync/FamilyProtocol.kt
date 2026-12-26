// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.sync

import lying.fengfeng.foodrecords.entities.FoodInfo
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Call
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

internal fun canonicalEndpoint(raw: String): String {
    val trimmed = raw.trim()
    val parsed = try { java.net.URI(trimmed) } catch (_: Exception) { throw IllegalArgumentException("Invalid URL") }
    require(parsed.scheme.equals("https", ignoreCase = true) && parsed.rawUserInfo == null &&
        parsed.rawFragment == null && parsed.rawQuery == null && parsed.rawPath in listOf("", "/"))
    val url = trimmed.toHttpUrlOrNull() ?: throw IllegalArgumentException("Invalid URL")
    require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
        url.encodedPath == "/" && url.query == null && url.fragment == null) { "HTTPS origin required" }
    return url.toString().removeSuffix("/")
}

internal fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

internal fun validId(value: String): Boolean =
    try { UUID.fromString(value).toString() == value } catch (_: IllegalArgumentException) { false }

internal fun FoodInfo.toJson(): JSONObject = JSONObject()
    .put("uuid", uuid).put("foodName", foodName).put("productionDate", productionDate)
    .put("foodType", foodType).put("shelfLife", shelfLife).put("expirationDate", expirationDate)
    .put("amount", amount).put("tips", tips)

internal fun JSONObject.toFood(): FoodInfo {
    fun text(key: String, max: Int): String {
        val str = get(key) as? String ?: throw IllegalArgumentException("Invalid text")
        require(str.codePointCount(0, str.length) <= max && !str.contains('\u0000'))
        require(Charsets.UTF_8.newEncoder().canEncode(str))
        return str
    }
    val id = text("uuid", 36)
    val rawAmount = get("amount")
    require(rawAmount is Int || rawAmount is Long)
    val amount = (rawAmount as Number).toLong()
    val name = text("foodName", 200)
    val production = text("productionDate", 13)
    val expiration = text("expirationDate", 13)
    val shelfLife = text("shelfLife", 6)
    val date = Regex("(0|[1-9][0-9]{0,12})")
    require(validId(id) && amount in 0..Int.MAX_VALUE.toLong() && name.isNotBlank())
    require(date.matches(production) && date.matches(expiration) && Regex("[0-9]{0,6}").matches(shelfLife))
    require(expiration != "0" || shelfLife.isNotEmpty())
    return FoodInfo(name, production, text("foodType", 200), shelfLife, expiration, id,
        amount.toInt(), text("tips", 4000))
}

internal data class RemoteChange(val id: String, val revision: Long, val sequence: Long, val food: String?) {
    companion object {
        fun parse(json: JSONObject): RemoteChange {
            val id = json.getString("id")
            val rev = json.getLong("revision")
            val seq = json.getLong("sequence")
            require(validId(id) && rev > 0 && seq > 0) { "Invalid revision" }
            val food = if (json.getBoolean("deleted")) {
                require(json.isNull("food")); null
            } else json.getJSONObject("food").also { require(it.toFood().uuid == id) }.toString()
            return RemoteChange(id, rev, seq, food)
        }
    }
}
internal data class MemberInfo(val familyId: String, val familyName: String, val memberId: String,
                               val memberName: String, val role: String)
internal data class FamilyMember(val id: String, val name: String, val role: String, val revoked: Boolean)
internal data class HttpResult(val code: Int, val json: JSONObject)
internal class SyncHttpException(val code: Int, val error: String = "") : IOException("Server response")

internal object FamilyProtocol {
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS).build()
    private val media = "application/json; charset=utf-8".toMediaType()

    fun call(origin: String, path: String, token: String? = null, payload: JSONObject? = null,
             before: ((Call) -> Unit)? = null, after: ((Call) -> Unit)? = null): HttpResult {
        require(canonicalEndpoint(origin) == origin && path.startsWith("/v1/"))
        val request = Request.Builder().url(origin + path).header("Accept", "application/json")
            .header("Cache-Control", "no-store")
        if (token != null) request.header("Authorization", "Bearer $token")
        if (payload != null) request.post(payload.toString().toRequestBody(media))
        val call = http.newCall(request.build())
        before?.invoke(call)
        try { call.execute().use { response ->
            val source = response.body.source()
            // Never allocate an unbounded response, even for an untrusted configured server.
            val limit = 8L * 1024 * 1024
            if (source.request(limit + 1)) throw IOException("Response too large")
            val text = source.readUtf8()
            val json = try { JSONObject(text) } catch (_: Exception) {
                if (!response.isSuccessful) throw SyncHttpException(response.code) else throw IOException("Invalid response")
            }
            return HttpResult(response.code, json)
        } } finally { after?.invoke(call) }
    }

    fun successful(result: HttpResult): JSONObject {
        if (result.code !in 200..299) throw SyncHttpException(result.code, result.json.optString("error"))
        return result.json
    }
    fun me(origin: String, token: String): MemberInfo {
        val json = successful(call(origin, "/v1/me", token))
        return MemberInfo(json.getString("family_id"), json.getString("family_name"),
            json.getString("member_id"), json.getString("member_name"), json.getString("role")).also {
            require(validId(it.familyId) && validId(it.memberId) && it.role in listOf("owner", "member"))
        }
    }
}
