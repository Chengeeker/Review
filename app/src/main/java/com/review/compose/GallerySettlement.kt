package com.review.compose

import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

internal data class GallerySettlement(val committedPage: Int, val readyPage: Int?)

@Composable
internal fun rememberGallerySettlement(pager: PagerState, dragOrStripMoving: Boolean): GallerySettlement {
    val moving by rememberUpdatedState(dragOrStripMoving)
    var committedPage by remember(pager) { mutableIntStateOf(pager.currentPage) }
    var readyPage by remember(pager) { mutableStateOf<Int?>(null) }
    fun centeredPage() = galleryPlaybackCandidate(
        pager.currentPage, pager.settledPage, pager.currentPageOffsetFraction, moving || pager.isScrollInProgress,
    )
    val center by remember(pager) { derivedStateOf { centeredPage() } }
    LaunchedEffect(pager) {
        snapshotFlow { centeredPage() }.collectLatest { candidate ->
            readyPage = null
            if (candidate != null) {
                // A filmstrip can briefly report idle between release and the first fling frame.
                delay(120)
                if (centeredPage() == candidate) {
                    committedPage = candidate
                    readyPage = candidate
                }
            }
        }
    }
    return GallerySettlement(committedPage, readyPage?.takeIf { it == center })
}

internal fun galleryPlaybackCandidate(page: Int, settledPage: Int, offset: Float, moving: Boolean): Int? =
    page.takeIf { !moving && page == settledPage && offset == 0f }
