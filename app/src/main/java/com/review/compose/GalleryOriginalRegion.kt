package com.review.compose

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect as AndroidRect
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

internal data class GalleryRegionPlan(
    val rect: AndroidRect,
    val sampleSize: Int,
    val fittedLeft: Float,
    val fittedTop: Float,
    val fittedWidth: Float,
    val fittedHeight: Float,
    val originalWidth: Int,
    val originalHeight: Int,
)

/** Maps visible viewport back into source pixels instead of enlarging a preview bitmap. */
internal fun galleryRegionPlan(
    imageWidth: Int, imageHeight: Int,
    viewport: Size, zoom: Float, pan: Offset,
): GalleryRegionPlan? {
    if (imageWidth <= 0 || imageHeight <= 0 || viewport.width <= 0f || viewport.height <= 0f ||
        !zoom.isFinite() || zoom < 1f || !pan.x.isFinite() || !pan.y.isFinite()) return null
    val fit = min(viewport.width / imageWidth, viewport.height / imageHeight)
    if (fit <= 0f) return null
    val fittedW = imageWidth * fit
    val fittedH = imageHeight * fit
    val left = (viewport.width - fittedW) * .5f
    val top = (viewport.height - fittedH) * .5f
    val margin = 48f
    val visibleLeft = ( -margin - viewport.width * .5f - pan.x) / zoom + viewport.width * .5f
    val visibleTop = ( -margin - viewport.height * .5f - pan.y) / zoom + viewport.height * .5f
    val visibleRight = (viewport.width + margin - viewport.width * .5f - pan.x) / zoom + viewport.width * .5f
    val visibleBottom = (viewport.height + margin - viewport.height * .5f - pan.y) / zoom + viewport.height * .5f
    val sourceLeft = floor((visibleLeft - left) / fit).toInt().coerceIn(0, imageWidth)
    val sourceTop = floor((visibleTop - top) / fit).toInt().coerceIn(0, imageHeight)
    val sourceRight = ceil((visibleRight - left) / fit).toInt().coerceIn(0, imageWidth)
    val sourceBottom = ceil((visibleBottom - top) / fit).toInt().coerceIn(0, imageHeight)
    if (sourceRight <= sourceLeft || sourceBottom <= sourceTop) return null
    val regionWidth = sourceRight - sourceLeft
    val regionHeight = sourceBottom - sourceTop
    var sample = 1
    // Keep the decoded tile below ~4 million ARGB pixels. Avoid full-image allocations.
    while (regionWidth.toLong() * regionHeight > 4_194_304L * sample * sample ||
        regionWidth / sample > 2560 || regionHeight / sample > 2560) {
        sample *= 2
    }
    val pixelPerScreen = 1f / (fit * zoom)
    while (sample * 2 <= pixelPerScreen && sample < 32) sample *= 2
    return GalleryRegionPlan(
        AndroidRect(sourceLeft, sourceTop, sourceRight, sourceBottom), sample,
        left, top, fittedW, fittedH, imageWidth, imageHeight,
    )
}

/** EXIF coordinates refer to encoded pixels; the preview is already orientation-correct. */
private fun galleryUnrotateRegion(rect: AndroidRect, width: Int, height: Int, orientation: Int): AndroidRect = when (orientation) {
    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> AndroidRect(width - rect.right, rect.top, width - rect.left, rect.bottom)
    ExifInterface.ORIENTATION_ROTATE_180 -> AndroidRect(width - rect.right, height - rect.bottom, width - rect.left, height - rect.top)
    ExifInterface.ORIENTATION_FLIP_VERTICAL -> AndroidRect(rect.left, height - rect.bottom, rect.right, height - rect.top)
    ExifInterface.ORIENTATION_TRANSPOSE -> AndroidRect(rect.top, rect.left, rect.bottom, rect.right)
    ExifInterface.ORIENTATION_ROTATE_90 -> AndroidRect(rect.top, height - rect.right, rect.bottom, height - rect.left)
    ExifInterface.ORIENTATION_TRANSVERSE -> AndroidRect(width - rect.bottom, height - rect.right, width - rect.top, height - rect.left)
    ExifInterface.ORIENTATION_ROTATE_270 -> AndroidRect(width - rect.bottom, rect.left, width - rect.top, rect.right)
    else -> AndroidRect(rect)
}

internal fun orientGalleryBitmap(bitmap: Bitmap, orientation: Int): Bitmap {
    val matrix = Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> setValues(floatArrayOf(0f,1f,0f, 1f,0f,0f, 0f,0f,1f))
            ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> setValues(floatArrayOf(0f,-1f,0f, -1f,0f,0f, 0f,0f,1f))
            ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(270f)
            else -> return bitmap
        }
    }
    val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    if (rotated !== bitmap) bitmap.recycle()
    return rotated
}

private data class GalleryDecodedTile(val bitmap: Bitmap, val plan: GalleryRegionPlan)

internal fun galleryPhotoOrientation(file: File): Int = try {
    ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
} catch (_: IOException) {
    ExifInterface.ORIENTATION_NORMAL
}

@Composable
internal fun GalleryOriginalRegion(file: File, preview: Bitmap, viewport: Size, transform: () -> Pair<Float, Offset>) {
    if (Build.VERSION.SDK_INT >= 34 && preview.hasGainmap()) return
    val currentTransform by rememberUpdatedState(transform)
    var region by remember(file, preview, viewport) { mutableStateOf<GalleryDecodedTile?>(null) }
    LaunchedEffect(file, preview, viewport) {
        val fit = minOf(viewport.width / preview.width, viewport.height / preview.height)
        var unsupported = false
        snapshotFlow { currentTransform() }.collectLatest { (zoom, pan) ->
            if (unsupported || fit * zoom <= 1.05f) {
                region = null
                return@collectLatest
            }
            delay(80)
            try {
                region = withContext(Dispatchers.IO) { decodeGalleryRegion(file, preview, viewport, zoom, pan) }
            } catch (_: IOException) {
                unsupported = true
                region = null
            } catch (_: IllegalArgumentException) {
                unsupported = true
                region = null
            } catch (_: OutOfMemoryError) {
                unsupported = true
                region = null
            }
        }
    }
    region?.let { tile ->
        Canvas(Modifier.fillMaxSize()) {
            val p = tile.plan
            val src = p.rect
            val left = (p.fittedLeft + src.left.toFloat() / p.originalWidth * p.fittedWidth).roundToInt()
            val top = (p.fittedTop + src.top.toFloat() / p.originalHeight * p.fittedHeight).roundToInt()
            val right = (p.fittedLeft + src.right.toFloat() / p.originalWidth * p.fittedWidth).roundToInt()
            val bottom = (p.fittedTop + src.bottom.toFloat() / p.originalHeight * p.fittedHeight).roundToInt()
            drawImage(tile.bitmap.asImageBitmap(), dstOffset = IntOffset(left, top),
                dstSize = IntSize((right - left).coerceAtLeast(1), (bottom - top).coerceAtLeast(1)),
                filterQuality = FilterQuality.Medium)
        }
    }
}

@Suppress("DEPRECATION")
private fun decodeGalleryRegion(file: File, preview: Bitmap, viewport: Size, zoom: Float, pan: Offset): GalleryDecodedTile? {
    val decoder = BitmapRegionDecoder.newInstance(file.absolutePath, false) ?: return null
    try {
        val orientation = galleryPhotoOrientation(file)
        val sideways = orientation in ExifInterface.ORIENTATION_TRANSPOSE..ExifInterface.ORIENTATION_ROTATE_270
        val width = if (sideways) decoder.height else decoder.width
        val height = if (sideways) decoder.width else decoder.height
        val plan = galleryRegionPlan(width, height, viewport, zoom, pan) ?: return null
        if (width.toDouble() <= preview.width.toDouble() * plan.sampleSize &&
            height.toDouble() <= preview.height.toDouble() * plan.sampleSize) return null
        val raw = galleryUnrotateRegion(plan.rect, decoder.width, decoder.height, orientation)
        val bitmap = decoder.decodeRegion(raw, BitmapFactory.Options().apply {
            inSampleSize = plan.sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }) ?: return null
        return GalleryDecodedTile(orientGalleryBitmap(bitmap, orientation), plan)
    } finally {
        decoder.recycle()
    }
}
