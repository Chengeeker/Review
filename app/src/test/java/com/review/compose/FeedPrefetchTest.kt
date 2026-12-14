package com.review.compose

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedPrefetchTest {
    @Test fun plainTextBypassKeepsEveryRichTokenFamily() {
        assertFalse(mayHaveRichText("纯文字，第二行\n123 😃"))
        for (token in listOf("@a", "#topic#", "[笑]", "http://example.org", "https://example.org"))
            assertTrue(mayHaveRichText("prefix " + token))
    }

    @Test fun delayDistantRowsUntilReachableFromEitherDirection() {
        for (sign in listOf(-1f, 1f)) {
            assertFalse(withinFeedPrefetchRange(sign * 5f, 900))
            assertFalse(withinFeedPrefetchRange(sign * 16f, 193))
            assertTrue(withinFeedPrefetchRange(sign * 16f, 192))
            assertTrue(withinFeedPrefetchRange(sign * 150f, 1600))
            assertTrue(withinFeedPrefetchRange(sign * 0.5f, 32))
            assertTrue(withinFeedPrefetchRange(sign * 0.5f, -1))
        }
    }

    @Test fun bothDirectionsRetainFastAndNearEdgeWork() {
        for (sign in listOf(-1f, 1f)) {
            assertTrue(deferFeedPrefetch(sign * 0.6f, 200))
            assertTrue(deferFeedPrefetch(sign * 2f, 33))
            assertFalse(deferFeedPrefetch(sign * 2f, 32))
            assertFalse(deferFeedPrefetch(sign * 3f, 300))
            assertFalse(deferFeedPrefetch(sign, -1))
        }
    }
}
