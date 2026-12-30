package app.storywire.player

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import app.storywire.player.catalog.ListeningBook
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Serves only catalog artwork, on demand, to callers granted read access by PlaybackService. */
class CarArtworkProvider : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri) = if (uri.pathSegments.size == 3) "image/png" else "image/jpeg"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val path = uri.pathSegments
        val player = path.size == 3 && path[1] == "now-playing"
        if (mode != "r" || path.firstOrNull() != "books" || (!player && path.size != 2)) throw FileNotFoundException()
        val app = requireNotNull(context).applicationContext as StorywireApplication
        val (reader, writer) = ParcelFileDescriptor.createPipe()
        app.container.applicationScope.launch(Dispatchers.IO) {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(writer).use { output ->
                    val row = app.carBooks.first().find { it.item.id == path.last() } ?: return@use
                    val cover = loadCover(app, row) ?: carJacket(row.item.title)
                    val bitmap = if (player) playerArtwork(cover) else cover
                    val format = if (player) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                    bitmap.compress(format, 90, output)
                }
            } catch (_: IOException) {
                // The host can drop a request as soon as the row scrolls off screen.
            }
        }
        return reader
    }

    private suspend fun loadCover(app: StorywireApplication, row: ListeningBook): Bitmap? =
        withTimeoutOrNull(5_000L) {
            // Indexed rows omit the phone player's saved cover. Read it before a
            // server refresh can exhaust the car's request timeout.
            val saved = row.device?.coverUri ?: app.container.libraryRepository.coverUri(row.item.id)
            saved?.let { decodeCover(app, it) }?.let { return@withTimeoutOrNull it }
            val ref = row.summary?.ref ?: return@withTimeoutOrNull null
            val source = app.container.remoteConnectionRegistry.cover(ref).getOrNull()
            source?.let { decodeCover(app, it) }
        }

    private suspend fun decodeCover(app: StorywireApplication, source: String): Bitmap? {
        val cover = Uri.parse(source)
        if (cover.scheme != "content" || cover.authority != "${app.packageName}.fileprovider") return null
        val request = ImageRequest.Builder(app).data(cover).size(512).allowHardware(false).build()
        return app.imageLoader.execute(request).image?.toBitmap()
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException()
}

internal fun jacketColor(title: String): Int {
    val palette = intArrayOf(0x131735, 0x22294F, 0x2B2D42, 0x214577, 0x392951)
    return 0xFF000000.toInt() or palette[(title.hashCode() and Int.MAX_VALUE) % palette.size]
}

// Auto center-crops the same image into a square player and a tall Maps card.
// Fit the entire jacket inside both crops, above the dashboard text and buttons.
internal fun playerArtwork(cover: Bitmap): Bitmap {
    val bitmap = Bitmap.createBitmap(512, 800, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val scale = 432f / maxOf(cover.width, cover.height)
    val halfWidth = (cover.width * scale / 2).toInt()
    val halfHeight = (cover.height * scale / 2).toInt()
    val bounds = Rect(256 - halfWidth, 370 - halfHeight, 256 + halfWidth, 370 + halfHeight)
    canvas.drawBitmap(cover, null, bounds, paint)
    return bitmap
}

internal fun carJacket(title: String): Bitmap {
    val bitmap = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    paint.shader = LinearGradient(0f, 0f, 512f, 512f, jacketColor(title), 0xFF0C142C.toInt(), Shader.TileMode.CLAMP)
    canvas.drawPaint(paint)
    paint.shader = null
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = 5f
    paint.color = 0xFF5387FF.toInt()
    for (radius in 36..216 step 20) canvas.drawCircle(256f, 48f, radius.toFloat(), paint)
    paint.style = Paint.Style.FILL
    paint.color = 0xFFFF654A.toInt()
    canvas.drawCircle(256f, 48f, 25f, paint)
    paint.color = 0xFFFFFDFC.toInt()
    paint.typeface = Typeface.DEFAULT_BOLD
    val label = title.ifBlank { "Untitled" }
    paint.textSize = if (label.length < 18) 64f else 44f
    val layout = StaticLayout.Builder.obtain(label, 0, label.length, paint, 448)
        .setAlignment(Layout.Alignment.ALIGN_CENTER)
        .setMaxLines(3)
        .setEllipsize(TextUtils.TruncateAt.END)
        .build()
    canvas.translate(32f, 384f - layout.height / 2f)
    layout.draw(canvas)
    return bitmap
}
