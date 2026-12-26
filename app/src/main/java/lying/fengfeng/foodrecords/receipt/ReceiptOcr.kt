// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.receipt

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Rect
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

/** Bundled, on-device Chinese + Latin recognition; no image/text network API. */
object ReceiptOcr {
    suspend fun read(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        val bitmap = decode(context, uri)
        try {
            val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
            try {
                // Keep bitmap alive until the task completes even if the caller leaves the dialog.
                val recognized = suspendCoroutine<Text> { continuation ->
                    recognizer.process(InputImage.fromBitmap(bitmap, 0))
                        .addOnSuccessListener { continuation.resume(it) }
                        .addOnFailureListener { continuation.resumeWithException(it) }
                        .addOnCanceledListener { continuation.resumeWithException(IllegalStateException("OCR canceled")) }
                }
                reconstructRows(recognized)
            } finally {
                recognizer.close()
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun decode(context: Context, uri: Uri): Bitmap {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0)
        var sample = 1
        while (bounds.outWidth / sample > 4096 || bounds.outHeight / sample > 4096 ||
               (bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) > 8_000_000L) {
            require(sample < (1 shl 20))
            sample *= 2
        }
        val orientation = runCatching {
            resolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
        val bitmap = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("Image cannot be decoded")
        val matrix = Matrix().apply {
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(-90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
            }
        }
        if (matrix.isIdentity) return bitmap
        return try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                .also { if (it !== bitmap) bitmap.recycle() }
        } catch (e: Throwable) {
            bitmap.recycle()
            throw e
        }
    }

    /** ML Kit may return columns as independent blocks; group overlapping line boxes. */
    private fun reconstructRows(text: Text): String {
        data class Segment(val rect: Rect, val text: String)
        val segments = text.textBlocks.flatMap { it.lines }.mapNotNull { line ->
            line.boundingBox?.let { Segment(it, line.text.trim()) }
        }.filter { it.text.isNotBlank() }.sortedWith(compareBy<Segment> { it.rect.centerY() }.thenBy { it.rect.left })
        if (segments.size < 2) return text.text.take(60_000)
        val rows = mutableListOf<MutableList<Segment>>()
        for (part in segments) {
            val last = rows.lastOrNull()
            val baseline = last?.firstOrNull()?.rect
            val overlap = baseline?.let { minOf(it.bottom, part.rect.bottom) - maxOf(it.top, part.rect.top) } ?: 0
            if (last != null && baseline != null && overlap > 0 && overlap * 2 >= minOf(baseline.height(), part.rect.height())) {
                last.add(part)
            } else {
                rows.add(mutableListOf(part))
            }
        }
        return rows.joinToString("\n") { row -> row.sortedBy { it.rect.left }.joinToString(" ") { it.text } }.take(60_000)
    }
}
