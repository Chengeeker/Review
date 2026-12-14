package com.review.compose

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedPrefetchTest {
    @Test fun cardTypeTracksStructureAndNotIdentity() {
        val post = Post("1", "A", text = "plain")
        val media = post.copy(images = listOf(Media("sample")))
        assertTrue(feedCardType(post) == FeedCardType.Text)
        assertTrue(feedCardType(media) == FeedCardType.SingleMedia)
        assertTrue(feedCardType(post.copy(images = List(3) { Media() })) == FeedCardType.MediaGrid)
        assertTrue(feedCardType(post.copy(images = List(9) { Media() })) == FeedCardType.MediaGrid)
        assertTrue(feedCardType(media.copy(repost = post)) == FeedCardType.Quote)
        assertTrue(feedCardType(media) == feedCardType(media.copy(id = "2", text = "changed")))
    }

    @Test fun plainTextBypassKeepsEveryRichTokenFamily() {
        assertFalse(mayHaveRichText("纯文字，第二行\n123 😃"))
        for (token in listOf("@a", "#topic#", "[笑]", "http://example.org", "https://example.org"))
            assertTrue(mayHaveRichText("prefix " + token))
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
