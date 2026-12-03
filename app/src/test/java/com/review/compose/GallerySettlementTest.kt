package com.review.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GallerySettlementTest {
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
}
