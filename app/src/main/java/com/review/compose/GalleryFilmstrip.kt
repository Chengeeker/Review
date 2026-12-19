package com.review.compose

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private val FilmstripEdge = 12.dp
private val FilmstripReferenceLimit = 400.dp
private val FilmstripScaleThreshold = 600.dp

internal data class GalleryFilmstripSize(val cellWidthPx: Int, val height: Dp, val scale: Float)

// The gallery may be in a split window. Rotating the same viewport keeps its short edge.
internal fun Density.galleryFilmstripSize(viewport: IntSize): GalleryFilmstripSize {
    val shortSide = minOf(viewport.width, viewport.height)
    val reference = (shortSide - 2 * FilmstripEdge.roundToPx()).coerceIn(0, FilmstripReferenceLimit.roundToPx())
    val extra = (shortSide - FilmstripScaleThreshold.toPx()).coerceAtLeast(0f)
    val scale = 1f + extra / FilmstripReferenceLimit.toPx()
    val pitch = reference * .16f
    return GalleryFilmstripSize((pitch * scale).roundToInt().coerceAtLeast(1), 64.dp * scale, scale)
}

@Composable
internal fun currentFilmstripSize(viewport: Rect = Rect.Zero): GalleryFilmstripSize =
    LocalDensity.current.galleryFilmstripSize(
        if (viewport.isEmpty) LocalWindowInfo.current.containerSize
        else IntSize(viewport.width.roundToInt(), viewport.height.roundToInt()),
    )

// Measure the track after system insets. Both the layout and fling math need the same integer pitch.
@Composable
internal fun GalleryFilmstrip(
    modifier: Modifier,
    size: GalleryFilmstripSize = currentFilmstripSize(),
    content: @Composable (cell: Dp, cellPixels: Float, padding: PaddingValues, scale: Float) -> Unit,
) {
    BoxWithConstraints(modifier.padding(horizontal = FilmstripEdge).height(size.height)) {
        val cellPixels = size.cellWidthPx.coerceAtMost(constraints.maxWidth).coerceAtLeast(1).toFloat()
        val density = LocalDensity.current
        val cell = with(density) { cellPixels.toDp() }
        // Keep exactly one cell between the insets even when the remainder is odd.
        val spare = (constraints.maxWidth - cellPixels.toInt()).coerceAtLeast(0)
        val padding = with(density) {
            PaddingValues(start = (spare / 2).toDp(), end = (spare - spare / 2).toDp())
        }
        content(cell, cellPixels, padding, size.scale)
    }
}
