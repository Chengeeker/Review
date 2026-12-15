package com.review.compose

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner

val LocalPageActive = staticCompositionLocalOf { true }
val LocalReviewRoute = staticCompositionLocalOf<ReviewRoute?> { null }

private class PageLifecycle : LifecycleOwner {
    override val lifecycle = LifecycleRegistry(this)
}

@Composable
fun PageStack(routes: List<ReviewRoute>, content: @Composable (ReviewRoute) -> Unit) {
    PageStack(routes, { false }, content)
}

@Composable
fun PageStack(routes: List<ReviewRoute>, supportsPane: (ReviewRoute) -> Boolean,
              content: @Composable (ReviewRoute) -> Unit) {
    val mounted = remember(routes.firstOrNull()?.key) { mutableStateListOf<ReviewRoute>().apply { addAll(routes) } }
    val liveKeys = routes.map { it.key }
    val detail = routes.getOrNull(1)?.takeIf(supportsPane)
    SideEffect {
        // A new selection replaces the existing sibling. Only back navigates out of this pane.
        if (detail != null) mounted.removeAll { it.key !in liveKeys && supportsPane(it) }
        routes.forEach { if (it !in mounted) mounted.add(it) }
    }
    val host = LocalLifecycleOwner.current
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val width = constraints.maxWidth.toFloat()
        val panes = currentReadingPanes()
        val split = panes != null && detail != null
        val reveal = remember { Animatable(if (split) 1f else 0f) }
        val backProgress = detail?.backProgress
        LaunchedEffect(split, panes != null, backProgress) {
            when {
                panes == null -> reveal.snapTo(0f)
                split && backProgress != null -> reveal.snapTo(1f - backProgress.coerceIn(0f, 1f))
                split -> reveal.animateTo(1f, tween(320, easing = CubicBezierEasing(.215f, .61f, .355f, 1f)))
                else -> reveal.animateTo(0f, tween(220, easing = CubicBezierEasing(.55f, .055f, .675f, .19f)))
            }
        }
        val fraction = if (panes == null) 0f else reveal.value
        val listWidth = maxWidth - (maxWidth - (panes?.listWidth ?: maxWidth)) * fraction
        val windowWidth = maxWidth
        val detailWidth = windowWidth - (panes?.detailStart ?: 0.dp)
        mounted.toList().forEach { route -> key(route.key) {
            val live = route.key in liveKeys
            val root = route === routes.firstOrNull()
            val secondary = remember(route) { route === detail }
            val inPane = secondary && panes != null
            val listVisible = root && split && routes.size == 2
            val active = live && (listVisible || route.key == liveKeys.lastOrNull())
            val offset = remember { Animatable(if (route.name == "root") 0f else 1f) }
            val owner = remember { PageLifecycle() }
            val currentActive by rememberUpdatedState(active)
            DisposableEffect(host, owner) {
                fun sync() { owner.lifecycle.currentState = if (currentActive) host.lifecycle.currentState else minOf(host.lifecycle.currentState, Lifecycle.State.CREATED) }
                val observer = LifecycleEventObserver { _, _ -> sync() }
                host.lifecycle.addObserver(observer); sync()
                onDispose { host.lifecycle.removeObserver(observer); owner.lifecycle.currentState = Lifecycle.State.DESTROYED }
            }
            SideEffect { owner.lifecycle.currentState = if (active) host.lifecycle.currentState else minOf(host.lifecycle.currentState, Lifecycle.State.CREATED) }
            LaunchedEffect(live, route.backProgress) {
                if (live && route.backProgress != null) offset.snapTo(route.backProgress!!.coerceIn(0f, 1f))
                else if (live) offset.animateTo(0f, tween(320, easing = CubicBezierEasing(.215f, .61f, .355f, 1f)))
                else { offset.animateTo(1f, tween(220, easing = CubicBezierEasing(.55f, .055f, .675f, .19f))); mounted.remove(route) }
            }
            val page = when {
                root && panes != null -> Modifier.width(listWidth).fillMaxHeight().clipToBounds().testTag("reading-list-pane")
                inPane -> Modifier.absoluteOffset {
                    IntOffset((windowWidth - detailWidth * fraction).roundToPx(), 0)
                }.width(detailWidth).fillMaxHeight().clipToBounds().testTag("reading-detail-pane")
                else -> Modifier.fillMaxSize().graphicsLayer { translationX = offset.value * width * direction }
            }
            Box(page.align(AbsoluteAlignment.TopLeft)
                .then(if (active) Modifier else Modifier.clearAndSetSemantics {})) {
                CompositionLocalProvider(
                    LocalLifecycleOwner provides owner, LocalPageActive provides active, LocalReviewRoute provides route,
                    LocalListSelection provides detail.takeIf { listVisible }, LocalInDetailPane provides inPane,
                ) { content(route) }
            }
        } }
    }
}
