package com.review.compose

import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.border
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import com.kyant.backdrop.Backdrop as KyantBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.drawPlainBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import kotlin.math.roundToInt
import dev.chengeeker.glass.currentGlass
import dev.chengeeker.glass.customOptics

// Reuse the page's existing GPU recording; never capture the navigation into its own source.
internal class NavigationBackdrop(
    val source: GraphicsLayer,
    val origin: () -> Offset,
    val color: Color,
    val crossWindow: Boolean = false,
) : KyantBackdrop {
    override val isCoordinatesDependent = true

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
    ) {
        if (coordinates == null || !coordinates.isAttached) return
        val origin = if (crossWindow) coordinates.positionOnScreen() else coordinates.positionInRoot()
        val sourceOrigin = this@NavigationBackdrop.origin()
        if (!origin.isSpecified || !sourceOrigin.isSpecified) return
        drawRect(color)
        translate(sourceOrigin.x - origin.x, sourceOrigin.y - origin.y) {
            drawLayer(source)
        }
    }
}

// Both ModalBottomSheet and DropdownMenu have their own window origins.
@Composable
internal fun menuGlass(shape: RoundedCornerShape): Modifier? {
    val model = LocalReview.current
    val backdrop = LocalBackdrop.current ?: return null
    if (!model.bool("liquidGlass")) return null
    val colors = MaterialTheme.colorScheme
    val translucent = model.bool("translucentNavigationGlass")
    val custom = currentGlass()
    val tint = (if (colors.surface.luminance() < .5f) Color.Black else Color.White)
        .copy(alpha = if (custom != null || translucent) .56f else .76f)
    val radius = custom?.blur?.dp ?: if (translucent) 6.dp else 2.dp
    // Only run the legacy capture loop while the popup is attached, including its exit animation.
    if (android.os.Build.VERSION.SDK_INT < 33) return Modifier.clip(shape).composed {
        frostedBackdrop(tint, panel = true, blur = radius, panelAlpha = tint.alpha, crossWindow = true)
    }
    val scene = colors.background
    val source = remember(backdrop, scene) { NavigationBackdrop(backdrop.layer, { backdrop.screenOrigin }, scene, crossWindow = true) }
    return Modifier.drawBackdrop(
        backdrop = source, shape = { shape },
        effects = {
            if (custom != null) return@drawBackdrop customOptics(custom)
            blur(radius.toPx())
            lens(24.dp.toPx(), 24.dp.toPx())
        },
        highlight = if (custom != null) null else ({ Highlight.Default.copy(alpha = .35f) }),
        shadow = null,
        onDrawSurface = { drawRect(tint) },
    )
}

internal fun navigationGlassTint(sceneColor: Color, dark: Boolean, translucent: Boolean): Color =
    (if (dark) sceneColor else if (translucent) Color(0xFFF5F5F5) else Color.White)
        .copy(alpha = if (!translucent) .75f else if (dark) .4f else .42f)

@RequiresApi(33)
@Composable
internal fun BackdropNavigation(
    backdrop: GraphicsLayer,
    sourceOrigin: () -> Offset,
    labels: GraphicsLayer,
    activeLabels: GraphicsLayer,
    translucent: Boolean,
    position: Float,
    pressed: Float,
    dark: Boolean,
    sceneColor: Color,
    modifier: Modifier,
    count: Int,
) {
    val origin by rememberUpdatedState(sourceOrigin)
    val source = remember(backdrop, sceneColor) { NavigationBackdrop(backdrop, { origin() }, sceneColor) }
    val panel = rememberLayerBackdrop()
    val surface = rememberLayerBackdrop()
    val panelSource = rememberCombinedBackdrop(source, panel)
    val waterSource = rememberCombinedBackdrop(source, surface)
    val density = LocalDensity.current
    val currentPosition by rememberUpdatedState(position)
    var velocity by remember { mutableFloatStateOf(0f) }
    val water = pressed > .001f
    LaunchedEffect(water) {
        velocity = 0f
        if (water) {
            var previousTime = withFrameNanos { it }
            var previousPosition = currentPosition
            while (true) {
                val time = withFrameNanos { it }
                velocity = (currentPosition - previousPosition) * 1_000_000_000f / (time - previousTime)
                previousTime = time
                previousPosition = currentPosition
            }
        }
    }
    val navigationRim = remember { Brush.verticalGradient(listOf(Color.White.copy(alpha = .45f), Color.White.copy(alpha = .12f))) }
    val custom = currentGlass()
    val clear = translucent || custom != null
    val tint = navigationGlassTint(sceneColor, dark, clear)
    BoxWithConstraints(modifier) {
        val barWidth = maxWidth - 40.dp
        val barHeight = maxHeight - 30.dp
        val slot = (maxWidth - 48.dp) / count
        val jelly = navigationMaterialJelly(velocity, pressed)
        val width = (slot * (1 + .06f * pressed) + 24.dp * pressed) * jelly[0]
        val height = ((barHeight - 8.dp) * (1 + .06f * pressed) + 16.dp * pressed) * jelly[1]
        val left = 24.dp + slot * (position + .5f) - width / 2
        val top = (maxHeight - height) / 2
        val pill = with(density) { Rect(left.toPx(), top.toPx(), (left + width).toPx(), (top + height).toPx()) }
        val mask = remember(pill) {
            Path().apply { addRoundRect(RoundRect(pill, CornerRadius(pill.height / 2))) }
        }
        Box(Modifier.fillMaxSize().then(if (water) Modifier.layerBackdrop(surface) else Modifier)) {
            Box(
                Modifier.offset(20.dp, 15.dp).size(barWidth, barHeight)
                    .drawBackdrop(
                        backdrop = source,
                        shape = { RoundedCornerShape(50) },
                        effects = {
                            if (custom != null) return@drawBackdrop customOptics(custom)
                            blur((if (translucent && !dark) 6f else 2f).dp.toPx())
                            lens(24.dp.toPx(), 24.dp.toPx())
                        },
                        highlight = if (custom != null) null else ({ Highlight.Default.copy(alpha = if (dark) .35f else .65f) }),
                        shadow = null,
                        exportedBackdrop = panel,
                        onDrawSurface = { drawRect(tint) },
                    )
                    .then(if (dark && custom == null) Modifier.border(.75.dp, navigationRim, RoundedCornerShape(50)) else Modifier)
            )
            Box(
                Modifier.offset { IntOffset(with(density) { left.toPx().roundToInt() }, with(density) { top.toPx().roundToInt() }) }
                    .size(width, height)
                    .graphicsLayer { alpha = 1f - pressed }
                    .drawPlainBackdrop(
                        backdrop = panelSource,
                        shape = { RoundedCornerShape(50) },
                        effects = { if (custom == null) blur(6.dp.toPx()) },
                        onDrawSurface = {
                            drawRect((if (dark) Color.White else Color.Black).copy(
                                alpha = if (clear && !dark) .08f else 38f / 255,
                            ))
                        },
                    )
            )
            Box(Modifier.fillMaxSize().drawWithContent {
                clipPath(mask, ClipOp.Difference) { drawLayer(labels) }
                clipPath(mask) { drawLayer(activeLabels) }
            })
        }
        if (water) {
            Box(
                Modifier.offset { IntOffset(with(density) { left.toPx().roundToInt() }, with(density) { top.toPx().roundToInt() }) }
                    .size(width, height)
                    .graphicsLayer { alpha = pressed }
                    .drawBackdrop(
                        backdrop = waterSource,
                        shape = { RoundedCornerShape(50) },
                        effects = {
                            if (custom != null) return@drawBackdrop customOptics(custom, water = pressed)
                            lens(10.dp.toPx() * pressed, 14.dp.toPx() * pressed, chromaticAberration = true)
                        },
                        highlight = if (custom != null) null else ({ Highlight.Default.copy(alpha = pressed) }),
                        shadow = null,
                    )
            )
        }
    }
}

