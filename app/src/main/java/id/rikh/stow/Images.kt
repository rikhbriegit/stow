package id.rikh.stow

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.exifinterface.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File

/** Decodes a photo no larger than [maxSide] on its long edge, rotated upright per EXIF. */
fun loadUpright(path: String, maxSide: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
    val bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val deg = runCatching { ExifInterface(path).rotationDegrees }.getOrDefault(0)
    if (deg == 0) return bmp
    val m = Matrix().apply { postRotate(deg.toFloat()) }
    return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
}

fun copyUriToFile(context: Context, uri: Uri, dest: File): Boolean = runCatching {
    context.contentResolver.openInputStream(uri)?.use { input ->
        dest.outputStream().use { input.copyTo(it) }
    } ?: return false
    true
}.getOrDefault(false)

/** Square thumbnail from the top of the document, where titles and names usually are. */
fun makeThumb(path: String, dest: File): String = runCatching {
    val bmp = loadUpright(path, 800) ?: return ""
    val side = minOf(bmp.width, bmp.height)
    val left = (bmp.width - side) / 2
    val crop = Bitmap.createBitmap(bmp, left, 0, side, side)
    val small = Bitmap.createScaledBitmap(crop, 200, 200, true)
    dest.parentFile?.mkdirs()
    dest.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }
    dest.absolutePath
}.getOrDefault("")

/** Renders the first [maxPages] pages of a PDF to JPEG files and returns their paths. */
fun renderPdf(pdf: File, maxPages: Int, outPrefix: String): List<String> {
    val out = ArrayList<String>()
    ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
        PdfRenderer(pfd).use { renderer ->
            for (i in 0 until minOf(renderer.pageCount, maxPages)) {
                renderer.openPage(i).use { page ->
                    val scale = 1800f / maxOf(page.width, page.height)
                    val bmp = Bitmap.createBitmap((page.width * scale).toInt(), (page.height * scale).toInt(), Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    val f = File("${outPrefix}_p${i + 1}.jpg")
                    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                    out.add(f.absolutePath)
                }
            }
        }
    }
    return out
}

/**
 * Text of each page of a PDF, up to [maxPages]. Uses the PDF's own text where it has one (Android 15 and later),
 * otherwise renders the page and reads it. The first page is also saved as a picture to [firstPage] when given.
 */
suspend fun readPdfPages(
    pdf: File, maxPages: Int, firstPage: File?, recognizer: TextRecognizer?, progress: (Int, Int) -> Unit = { _, _ -> },
): List<String> {
    val out = ArrayList<String>()
    val pfd = withContext(Dispatchers.IO) { ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY) }
    pfd.use {
        val renderer = withContext(Dispatchers.IO) { PdfRenderer(pfd) }
        renderer.use {
            val n = minOf(renderer.pageCount, maxPages)
            for (i in 0 until n) {
                progress(i + 1, n)
                var bmp: Bitmap? = null
                var own = ""
                withContext(Dispatchers.IO) {
                    renderer.openPage(i).use { page ->
                        if (Build.VERSION.SDK_INT >= 35) {
                            own = runCatching { page.textContents.joinToString("\n") { it.text } }.getOrDefault("")
                        }
                        val needPicture = (i == 0 && firstPage != null) || own.trim().length < 40
                        if (needPicture) {
                            val scale = 2048f / maxOf(page.width, page.height)
                            val b = Bitmap.createBitmap((page.width * scale).toInt(), (page.height * scale).toInt(), Bitmap.Config.ARGB_8888)
                            b.eraseColor(Color.WHITE)
                            page.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            bmp = b
                        }
                    }
                    if (i == 0 && firstPage != null) bmp?.let { b -> firstPage.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
                }
                val text = if (own.trim().length >= 40) own else bmp?.let { readText(it, 0, recognizer) } ?: ""
                out.add(text.trim())
            }
        }
    }
    return out
}

/**
 * Reads the text in an image with the recognisers bundled in the app. Runs on the phone; no network.
 * A single document is also read with the Chinese recogniser (which reads Latin letters too); its reading is
 * kept when the document carries Chinese characters. Library scans pass their own Latin recogniser.
 */
suspend fun readText(bitmap: Bitmap, rotation: Int = 0, recognizer: TextRecognizer? = null): String {
    val latin = readWith(recognizer ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS), bitmap, rotation, close = recognizer == null)
    if (recognizer != null) return latin
    val han = runCatching {
        readWith(TextRecognition.getClient(com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions.Builder().build()), bitmap, rotation, close = true)
    }.getOrDefault("")
    return if (han.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN } >= 4) han else latin
}

private suspend fun readWith(r: TextRecognizer, bitmap: Bitmap, rotation: Int, close: Boolean): String = try {
    val result = r.process(InputImage.fromBitmap(bitmap, rotation)).await()
    val lines = result.textBlocks.flatMap { it.lines }.mapNotNull { l ->
        val b = l.boundingBox ?: return@mapNotNull null
        OcrLine(l.text, b.left, b.top, b.right, b.bottom, l.angle)
    }
    if (lines.isEmpty()) result.text else layoutRows(lines)
} finally {
    if (close) r.close()
}

/** Decodes a picture behind a content URI at no more than [maxSide] pixels. Null for tiny or unreadable images. */
fun decodeUri(context: Context, uri: Uri, maxSide: Int, minSide: Int = 0): Bitmap? = runCatching {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
    if (o.outWidth <= 0 || o.outHeight <= 0 || minOf(o.outWidth, o.outHeight) < minSide) return null
    var sample = 1
    while (maxOf(o.outWidth, o.outHeight) / sample > maxSide) sample *= 2
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
}.getOrNull()

/**
 * A copy of the picture with the folder's stamp drawn along the bottom edge, for copies that leave the phone.
 * The kept original is never changed.
 */
fun stampedJpeg(path: String, stamp: String, maxSide: Int = 2400): ByteArray? = runCatching {
    val src = loadUpright(path, maxSide) ?: return null
    val bmp = src.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
    val c = android.graphics.Canvas(bmp)
    val size = (minOf(bmp.width, bmp.height) * 0.035f).coerceIn(18f, 64f)
    val band = size * 2.1f
    c.drawRect(0f, bmp.height - band, bmp.width.toFloat(), bmp.height.toFloat(), android.graphics.Paint().apply { color = 0xB3000000.toInt() })
    val text = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE; textSize = size; typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        letterSpacing = 0.06f
    }
    val mark = android.graphics.Paint(text).apply { color = 0xFF5FE3C0.toInt(); typeface = android.graphics.Typeface.DEFAULT }
    val y = bmp.height - band / 2 + size / 3
    c.drawText(stamp, size * 0.8f, y, text)
    val brand = "Stow"
    c.drawText(brand, bmp.width - size * 0.8f - mark.measureText(brand), y, mark)
    java.io.ByteArrayOutputStream().also { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
}.getOrNull()
