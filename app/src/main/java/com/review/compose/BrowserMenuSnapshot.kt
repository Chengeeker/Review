package com.review.compose

import android.app.Activity
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.WindowManager
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize

internal class BrowserMenuSnapshot(val layer: GraphicsLayer, val screenOrigin: Offset)

// A WebView RenderNode must not be replayed in another window. Read the Activity buffer once.
// The dropdown has a separate window, so its own content is never part of the sample.
@Composable
internal fun rememberBrowserMenuSnapshot(active: Boolean): BrowserMenuSnapshot? {
    if (!active || Build.VERSION.SDK_INT < 26) return null
    val view = LocalView.current
    val activity = generateSequence(LocalContext.current) { (it as? ContextWrapper)?.baseContext }
        .filterIsInstance<Activity>().firstOrNull() ?: return null
    val window = activity.window
    if (!view.isAttachedToWindow || view.width == 0 || view.height == 0 ||
        window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0) return null
    val targetSize = IntSize(view.width, view.height)
    val layer = rememberGraphicsLayer()
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    var result by remember(view, targetSize, layer) { mutableStateOf<BrowserMenuSnapshot?>(null) }
    DisposableEffect(view, targetSize, layer, density, direction) {
        var attached = true
        val point = IntArray(2)
        view.getLocationInWindow(point)
        val area = Rect(point[0], point[1], point[0] + targetSize.width, point[1] + targetSize.height)
        view.getLocationOnScreen(point)
        val origin = Offset(point[0].toFloat(), point[1].toFloat())
        val bitmap = Bitmap.createBitmap((targetSize.width + 3) / 4, (targetSize.height + 3) / 4, Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(window, area, bitmap, { status ->
                if (attached && view.isAttachedToWindow && status == PixelCopy.SUCCESS && !layer.isReleased) {
                    val image = bitmap.asImageBitmap()
                    layer.record(density, direction, targetSize) { drawImage(image, dstSize = targetSize) }
                    result = BrowserMenuSnapshot(layer, origin)
                } else {
                    bitmap.recycle()
                }
            }, Handler(Looper.getMainLooper()))
        } catch (_: IllegalArgumentException) {
            // The Activity may have lost its surface between the click and the request.
            bitmap.recycle()
        }
        onDispose { attached = false }
    }
    return result
}
