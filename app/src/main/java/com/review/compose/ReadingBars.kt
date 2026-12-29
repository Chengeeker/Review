package com.review.compose

import dev.chengeeker.glass.currentGlass
import dev.chengeeker.glass.customOptics
import android.os.Build
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun rememberReadingBars(page: Any?, enabled: Boolean): ReadingBars? {
    val scope = rememberCoroutineScope()
    val threshold = with(LocalDensity.current) { 72.dp.toPx() }
    return remember(page, enabled, threshold) {
        if (enabled) ReadingBars(scope, threshold) else null
    }
}

internal class ReadingBars(private val scope: CoroutineScope, private val threshold: Float) :
    NestedScrollConnection {
    private val hidden = mutableFloatStateOf(0f)
    private var target = 0f
    private var settle: Job? = null

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput) return Offset.Zero
        if (consumed.y == 0f && available.y <= 0f) return Offset.Zero
        settle?.cancel()
        target = if (consumed.y < 0f) 1f else 0f
        hidden.floatValue = if (consumed.y >= 0f && available.y > 0f) 0f
            else (hidden.floatValue - consumed.y / threshold).coerceIn(0f, 1f)
        return Offset.Zero
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        settle?.cancel()
        val destination = target
        if (hidden.floatValue != destination) settle = scope.launch {
            animate(hidden.floatValue, destination, animationSpec = tween(180)) { value, _ ->
                hidden.floatValue = value
            }
        }
        return Velocity.Zero
    }

    fun slide(top: Boolean): Modifier = Modifier.layout { measurable, constraints ->
        val bar = measurable.measure(constraints)
        val travel = if (top) -bar.height else bar.height + 20.dp.roundToPx()
        layout(bar.width, bar.height) { bar.placeRelative(0, (hidden.floatValue * travel).roundToInt()) }
    }.semantics { if (hidden.floatValue == 1f) hideFromAccessibility() }
}

internal fun Modifier.readingScroll(bars: ReadingBars?): Modifier =
    if (bars == null) this else nestedScroll(bars)

internal fun Modifier.readingSlide(bars: ReadingBars?, top: Boolean): Modifier =
    if (bars == null) this else then(bars.slide(top))

@Composable
internal fun Modifier.reviewPageHeader(
    showBorder: Boolean = true,
    panel: Boolean = false,
    shape: RoundedCornerShape = RoundedCornerShape(0.dp),
): Modifier {
    val model = LocalReview.current
    val color = MaterialTheme.colorScheme.background
    val backdrop = LocalBackdrop.current
    val enabled = model.bool("liquidGlass")
    val glass = readingHeaderGlass(backdrop?.layer, { backdrop?.origin ?: Offset.Zero }, color,
        enabled, model.bool("translucentNavigationGlass"), shape)
    return galleryHeader().galleryChromeFade(backdrop).then(glass ?: Modifier.clip(shape).frostedBackdrop(color, panel = panel,
        blur = if (enabled) currentGlass()?.blur?.dp ?: 20.dp else 20.dp, showBorder = showBorder))
}

private const val StickyTabsKey = "review-sticky-tabs"
internal val PageTabsHeight = 48.dp

internal fun LazyListState.pageTabsOffset(): Int? =
    layoutInfo.visibleItemsInfo.firstOrNull { it.key == StickyTabsKey }?.offset?.coerceAtLeast(0)

@OptIn(ExperimentalFoundationApi::class)
internal fun LazyListScope.pageTabsPlaceholder() {
    stickyHeader(StickyTabsKey) { Spacer(Modifier.height(PageTabsHeight)) }
}

@Composable
internal fun rememberPageTabsOffset(state: LazyListState, refresh: PullToRefreshState): State<Int?> {
    val pullHeight = with(LocalDensity.current) { ReviewRefreshHeight.toPx() }
    return remember(state, refresh, pullHeight) {
        derivedStateOf { state.pageTabsOffset()?.plus((refresh.distanceFraction * pullHeight).toInt()) }
    }
}

@Composable
internal fun PageHeaderWithTabs(
    top: Dp,
    tabsOffset: State<Int?>? = null,
    showBorder: Boolean = false,
    tabs: @Composable () -> Unit = {},
    header: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val color = MaterialTheme.colorScheme.background
    val layer = rememberGraphicsLayer()
    val backdrop = remember(layer) { ReviewBackdrop(layer) }
    val pinned by remember(tabsOffset) { derivedStateOf { tabsOffset?.value == 0 } }
    val tabsInline by remember(tabsOffset) { derivedStateOf { (tabsOffset?.value ?: 0) > 0 } }
    CompositionLocalProvider(LocalBackdrop provides backdrop) {
        Box(Modifier.fillMaxSize().clipToBounds()) {
            Box(Modifier.fillMaxSize().recordBackdrop(backdrop).background(color)) { content() }
            if (tabsInline) {
                Box(Modifier.offset { IntOffset(0, top.roundToPx() + (tabsOffset?.value ?: 0)) }.galleryChromeFade(backdrop).background(color)) {
                    tabs()
                }
            }
            Column(Modifier.fillMaxWidth().reviewPageHeader(showBorder = showBorder)) {
                header()
                if (pinned) tabs()
            }
        }
    }
}

@Composable
private fun readingHeaderGlass(
    layer: GraphicsLayer?, origin: () -> Offset, color: Color, enabled: Boolean, translucent: Boolean,
    shape: RoundedCornerShape = RoundedCornerShape(0.dp),
): Modifier? {
    if (!enabled || layer == null || Build.VERSION.SDK_INT < 33) return null
    val custom = currentGlass()
    val source = remember(layer, color) { NavigationBackdrop(layer, origin, color) }
    val tint = (if (color.red + color.green + color.blue < 1.5f) color else Color.White)
        .copy(alpha = if (custom != null || translucent) .70f else .92f)
    return Modifier.drawBackdrop(
        backdrop = source,
        shape = { shape },
        effects = {
            if (custom != null) return@drawBackdrop customOptics(custom, header = true)
            blur((if (translucent) 6.dp else 2.dp).toPx())
            lens(24.dp.toPx(), 24.dp.toPx())
        },
        highlight = null,
        shadow = null,
        onDrawSurface = { drawRect(tint) },
    )
}
