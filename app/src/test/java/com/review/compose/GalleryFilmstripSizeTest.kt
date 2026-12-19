package com.review.compose

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w1250dp-h1330dp-mdpi")
class GalleryFilmstripSizeTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun rotationAndUltrawidePhonesKeepThePortraitPitch() {
        val phone = Density(1.75f)
        for (viewport in listOf(IntSize(720, 1600), IntSize(1600, 720), IntSize(2240, 720))) {
            assertEquals(GalleryFilmstripSize(108, 64.dp, 1f), phone.galleryFilmstripSize(viewport))
        }
        assertEquals(48, Density(1f).galleryFilmstripSize(IntSize(324, 800)).cellWidthPx)
        assertEquals(1, phone.galleryFilmstripSize(IntSize.Zero).cellWidthPx)
    }

    @Test fun onlyTheShortSideAbove600dpScalesBothDimensions() {
        val density = Density(1f)
        assertEquals(GalleryFilmstripSize(64, 64.dp, 1f), density.galleryFilmstripSize(IntSize(2200, 600)))
        assertEquals(GalleryFilmstripSize(80, 80.dp, 1.25f), density.galleryFilmstripSize(IntSize(700, 1400)))
        assertEquals(GalleryFilmstripSize(128, 128.dp, 2f), density.galleryFilmstripSize(IntSize(1600, 1000)))
        for (viewport in listOf(IntSize(1000, 1600), IntSize(1600, 1000))) {
            assertEquals(GalleryFilmstripSize(120, 96.dp, 1.5f), Density(1.25f).galleryFilmstripSize(viewport))
        }
    }

    @Test fun trackKeepsFirstMiddleAndLastCellsCenteredAcrossResizes() {
        val viewport = mutableStateOf(IntSize(360, 800))
        val page = mutableIntStateOf(0)
        ui.setContent {
            val size = Density(1f).galleryFilmstripSize(viewport.value)
            val modifier = Modifier.width(viewport.value.width.dp).testTag("track")
            val state = rememberLazyListState()
            GalleryFilmstrip(modifier, size) { cell, cellPixels, padding, _ ->
                LaunchedEffect(page.intValue, cellPixels) { state.scrollToItem(page.intValue) }
                LazyRow(modifier = Modifier.fillMaxSize(), state = state, contentPadding = padding) {
                    items(17) { index ->
                        Box(Modifier.width(cell).fillMaxHeight().testTag("cell-$index"))
                    }
                }
            }
        }
        fun verify(width: Int, height: Int, index: Int, pitch: Float, rowHeight: Float) {
            ui.runOnIdle {
                viewport.value = IntSize(width, height)
                page.intValue = index
            }
            ui.waitForIdle()
            val track = ui.onNodeWithTag("track").getUnclippedBoundsInRoot()
            val item = ui.onNodeWithTag("cell-$index").getUnclippedBoundsInRoot()
            assertEquals(width.toFloat(), (track.right - track.left).value, 1f)
            assertEquals(pitch, (item.right - item.left).value, .1f)
            assertEquals(rowHeight, (item.bottom - item.top).value, .1f)
            assertEquals((track.left + track.right).value / 2, (item.left + item.right).value / 2, 1f)
        }
        verify(360, 800, 0, 54f, 64f)
        verify(801, 360, 8, 54f, 64f)
        verify(1152, 800, 8, 96f, 96f)
        verify(1152, 800, 16, 96f, 96f)
        verify(360, 800, 16, 54f, 64f)
    }
}
