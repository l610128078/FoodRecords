// Added in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.catalog

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Resolve only an HTTPS origin, not a path, tokenized URL or arbitrary redirect. */
object CatalogOrigin {
    fun parse(value: String): HttpUrl? {
        val url = value.trim().toHttpUrlOrNull() ?: return null
        if (url.scheme != "https" || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            url.query != null || url.fragment != null || url.encodedPath != "/") return null
        // Reject explicit userinfo syntax even where username & password decode empty.
        if (value.trim().substringAfter("://").substringBefore('/').contains('@')) return null
        return url
    }
}

/** Atomic, private on-disk cache; no token, food name or personal information is stored here. */
class CatalogCache(private val directory: File) {
    private fun path(origin: HttpUrl): File {
        val key = MessageDigest.getInstance("SHA-256")
            .digest(origin.toString().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        return File(directory, "$key.json")
    }

    @Synchronized
    fun load(origin: HttpUrl, seed: FoodCatalogSnapshot): FoodCatalogSnapshot {
        val cached = runCatching {
            val file = path(origin)
            if (!file.isFile) return seed
            file.inputStream().use(FoodCatalog::readBounded).let(FoodCatalog::parse)
        }.getOrNull()
        return cached?.takeIf { it.version > seed.version } ?: seed
    }

    /** Require the new version to be strictly newer; corrupted or rollback data never replace cache. */
    @Synchronized
    fun install(origin: HttpUrl, bytes: ByteArray, seed: FoodCatalogSnapshot): FoodCatalogSnapshot {
        val candidate = FoodCatalog.parse(bytes)
        val previous = load(origin, seed)
        if (candidate.version < previous.version) throw IllegalArgumentException("Discarded stale catalog")
        if (candidate.version == previous.version) {
            require(candidate == previous) { "Catalog changed without a new version" }
            return previous
        }
        check(directory.isDirectory || directory.mkdirs())
        val target = path(origin)
        val temp = File.createTempFile("catalog-", ".tmp", directory)
        try {
            FileOutputStream(temp).use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            temp.delete()
        }
        return candidate
    }
}
