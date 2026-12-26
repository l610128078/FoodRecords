// Added in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.catalog

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Built-in reviewed seed + optional whole-snapshot refresh from the active, verified
 * family sync origin. No product names, photos, barcodes, credentials or family IDs
 * are uploaded to the endpoint. Caller never silently switches a connected origin.
 */
object FoodCatalogRepository {
    const val SEED_ASSET = "food_catalog_v1.json"
    @Volatile private var originProvider: () -> String? = { null }

    fun bindOriginProvider(provider: () -> String?) { originProvider = provider }
    fun currentOrigin(): String? = originProvider()?.let(CatalogOrigin::parse)?.toString()

    private val client = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    private fun seed(context: Context): FoodCatalogSnapshot =
        context.assets.open(SEED_ASSET).use(FoodCatalog::readBounded).let(FoodCatalog::parse)
    private fun cache(context: Context) = CatalogCache(File(context.noBackupFilesDir, "food_catalog"))

    /** Call on IO dispatcher. A missing or invalid cache gracefully uses the reviewed bundled seed. */
    fun snapshot(context: Context): FoodCatalogSnapshot {
        val seed = seed(context)
        val origin = currentOrigin()?.let(CatalogOrigin::parse) ?: return seed
        return cache(context).load(origin, seed)
    }

    /** Explicit user action only. Refresh uses a fixed GET path and reads a bounded whole snapshot. */
    @Synchronized
    fun refreshFromServer(context: Context, configuredBaseUrl: String): FoodCatalogSnapshot {
        val origin = CatalogOrigin.parse(configuredBaseUrl) ?: throw IOException("Invalid HTTPS origin")
        if (currentOrigin() != origin.toString()) throw IOException("Catalog origin is not currently connected")
        val seed = seed(context)
        val endpoint = origin.newBuilder().addPathSegments("v1/catalog").build()
        val request = Request.Builder().url(endpoint).get().header("Accept", "application/json").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Catalog HTTP ${response.code}")
            val body = response.body ?: throw IOException("Missing catalog body")
            if (body.contentLength() > CATALOG_MAX_BYTES) throw IOException("Catalog too large")
            if (body.contentType()?.subtype?.lowercase() != "json") throw IOException("Invalid catalog content type")
            val bytes = body.byteStream().use(FoodCatalog::readBounded)
            // Do not let a profile switch during network I/O install data into the wrong visible cache.
            if (currentOrigin() != origin.toString()) throw IOException("Catalog origin changed")
            return cache(context).install(origin, bytes, seed)
        }
    }
}
