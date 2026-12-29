package com.review.compose

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GallerySettlementTest {

    @Test fun partiallyCoveredSourceKeepsItsCropAndClipsTheLandingAndReopenArea() {
        val bounds = Rect(30f, -20f, 230f, 180f)
        val inWindow = Rect(30f, 0f, 230f, 180f)
        val bar = Rect(0f, 0f, 400f, 96f)
        val a = checkNotNull(galleryAnchor(bounds, inWindow, bar))
        assertEquals(bounds, a.bounds)
        assertEquals(Rect(30f, 96f, 230f, 180f), a.visible)
        assertEquals(116f, a.retainedHeight, 0f)
        val full = Rect(0f, 0f, 400f, 800f)
        assertEquals(a.visible, a.clipTo(full, 0f))
        assertEquals(96f, a.clipTo(full, .25f).top, 0f)
        assertEquals(96f, a.clipTo(full, .5f).top, 0f)
        assertEquals(48f, a.clipTo(full, .75f).top, .001f)
        assertEquals(full, a.clipTo(full, 1f))
        val landscape = Rect(0f, 200f, 400f, 500f)
        assertEquals(96f, a.clipTo(landscape, .2f).top, .001f)
        assertEquals(150f, a.clipTo(landscape, .75f).top, .001f)
    }

    @Test fun hiddenMovedOrDetachedHeadersAndFullyCoveredSourcesUseSafeFallbacks() {
        val b = Rect(20f, 80f, 200f, 200f)
        fun header(end: Float) = Rect(0f, 0f, 400f, end)
        assertNull(galleryAnchor(b, b, header(200f)))
        assertNull(galleryAnchor(b, Rect.Zero, header(80f)))
        assertEquals(1f, galleryAnchor(b, b, header(199f))!!.visible.height, 0f)
        assertEquals(20f, galleryAnchor(b, b, header(100f))!!.retainedHeight, 0f)
        val original = GalleryAnchor(b, b)
        assertEquals(original, galleryAnchor(b, b, null))
        assertEquals(original, galleryAnchor(b, b, header(80f)))
        assertEquals(original, galleryAnchor(b, b, Rect(250f, 0f, 400f, 150f)))
        assertEquals(original, galleryAnchor(b, b, Rect.Zero))
    }

    @Test fun temporaryVideoPagesAreIneligibleDuringDragAndFling() {
        assertNull(galleryPlaybackCandidate(1, 1, 0f, moving = true))
        assertNull(galleryPlaybackCandidate(2, 2, 0f, moving = true))
        assertEquals(3, galleryPlaybackCandidate(3, 3, 0f, moving = false))
    }

    @Test fun aReversedGestureMustReachAConfirmedCenter() {
        assertEquals(1, galleryPlaybackCandidate(1, 1, 0f, moving = false))
        assertNull(galleryPlaybackCandidate(1, 1, .01f, moving = false))
        assertNull(galleryPlaybackCandidate(0, 1, 0f, moving = false))
        assertNull(galleryPlaybackCandidate(1, 1, 0f, moving = true))
        assertEquals(1, galleryPlaybackCandidate(1, 1, 0f, moving = false))
    }

    @Test fun hostedFlightKeepsFullInWindowBoundsAndFadesChromeSymmetrically() {
        val bounds = Rect(30f, -20f, 230f, 180f)
        val inWindow = Rect(30f, 0f, 230f, 180f)
        val bar = Rect(0f, 0f, 400f, 96f)
        val full = Rect(0f, 0f, 400f, 800f)
        val a = checkNotNull(galleryAnchor(bounds, inWindow, bar))
        assertEquals(inWindow, a.inWindow)
        assertEquals(inWindow, a.hostedClipTo(full, 0f))
        assertEquals(full, a.hostedClipTo(full, 1f))
        assertEquals(Rect(15f, 0f, 315f, 490f), a.hostedClipTo(full, 0.5f))

        assertEquals(1f, galleryChromeAlpha(0f), 0f)
        assertEquals(0.5f, galleryChromeAlpha(0.3f), 0.001f)
        assertEquals(0f, galleryChromeAlpha(0.6f), 0f)
        assertEquals(0f, galleryChromeAlpha(1f), 0f)
    }
}
