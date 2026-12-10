package com.review.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GalleryOriginalRegionTest {
    @Test fun zoomUsesOriginalPixelsAndPanMovesTheDecodedRegion() {
        val viewport = Size(1080f, 2400f)
        val fitted = requireNotNull(galleryRegionPlan(8000, 6000, viewport, 1f, Offset.Zero))
        val zoomed = requireNotNull(galleryRegionPlan(8000, 6000, viewport, 8f, Offset.Zero))
        val panned = requireNotNull(galleryRegionPlan(8000, 6000, viewport, 8f, Offset(320f, 0f)))
        assertTrue(fitted.sampleSize > zoomed.sampleSize)
        assertEquals(1, zoomed.sampleSize)
        assertTrue(zoomed.rect.width() < fitted.rect.width())
        assertTrue(panned.rect.left < zoomed.rect.left)
    }

    @Test fun largeRegionsAreBoundedAndInvalidTransformsAreIgnored() {
        val viewport = Size(1440f, 3200f)
        val plan = requireNotNull(galleryRegionPlan(20000, 60000, viewport, 2f, Offset.Zero))
        assertTrue(plan.rect.width().toLong() * plan.rect.height() <= 4_194_304L * plan.sampleSize * plan.sampleSize)
        assertTrue(plan.rect.height() / plan.sampleSize <= 2560)
        assertNull(galleryRegionPlan(20000, 60000, viewport, Float.NaN, Offset.Zero))
        assertNull(galleryRegionPlan(0, 0, viewport, 2f, Offset.Zero))
    }
}
