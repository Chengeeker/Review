package com.review.compose

import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test

class ReadingPanesTest {
    @Test fun keepsPortraitAndCompactWindowsSingle() {
        assertNull(readingPanes(1000.dp, 1280.dp))
        assertNull(readingPanes(839.dp, 600.dp))
        assertNull(readingPanes(900.dp, 479.dp))
        assertNotNull(readingPanes(840.dp, 480.dp))
    }

    @Test fun respectsHingeAndMinimumPaneSizes() {
        assertEquals(ReadingPanes(482.dp, 518.dp), readingPanes(1024.dp, 768.dp, 490.dp to 510.dp))
        assertNull(readingPanes(1024.dp, 768.dp, 660.dp to 680.dp))
        assertNull(readingPanes(1024.dp, 768.dp, 290.dp to 320.dp))
    }
}
