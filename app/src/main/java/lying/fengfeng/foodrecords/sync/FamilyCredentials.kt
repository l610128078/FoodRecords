// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class FamilySession(val origin: String, val token: String, val member: MemberInfo) {
    val storageId: String get() = digest("$origin\n${member.familyId}\n${member.memberId}")
    override fun toString(): String = "FamilySession(origin=$origin, member=${member.memberId}, token=redacted)"
}

/** No credentials in preferences, backups, logs or UI state. Keystore key is non-exportable. */
internal class FamilyCredentials(context: Context,
    fileName: String = "family-session.enc", private val alias: String = "foodrecords-family-session-v1") {
    init { require(Regex("[A-Za-z0-9.-]+").matches(fileName) && fileName != "." && fileName != "..") }
    private val file = AtomicFile(File(context.noBackupFilesDir, fileName))
    private fun key(create: Boolean): SecretKey? {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build())
        }.generateKey()
    }
    fun save(session: FamilySession) {
        val value = JSONObject().put("origin", session.origin).put("token", session.token)
            .put("family_id", session.member.familyId).put("family_name", session.member.familyName)
            .put("member_id", session.member.memberId).put("member_name", session.member.memberName)
            .put("role", session.member.role).toString().toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(true)) }
        require(cipher.iv.size == 12)
        val encrypted = cipher.iv + cipher.doFinal(value)
        val output = file.startWrite()
        try { output.write(encrypted); file.finishWrite(output) }
        catch (e: Exception) { file.failWrite(output); throw e }
    }
    fun load(): FamilySession? {
        if (!file.baseFile.exists()) return null
        val bytes = file.readFully()
        require(bytes.size in 29..65536)
        val secret = key(false) ?: throw IllegalStateException("Missing key")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        }
        val json = JSONObject(String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8))
        return FamilySession(canonicalEndpoint(json.getString("origin")), json.getString("token"),
            MemberInfo(json.getString("family_id"), json.getString("family_name"), json.getString("member_id"),
                json.getString("member_name"), json.getString("role")))
    }
    fun clear() {
        // Destroy either the ciphertext or its key even if the other removal fails.
        val keyDeleted = runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null); if (containsAlias(alias)) deleteEntry(alias) }
        }.isSuccess
        runCatching { file.delete() }
        check(keyDeleted || !file.baseFile.exists()) { "Unable to remove credential" }
    }
}
