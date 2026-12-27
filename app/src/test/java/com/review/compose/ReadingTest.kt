package com.review.compose

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReadingTest {
    @Test fun layeredBirthdayCardUsesBackgroundCanvasAndOnlyBirthdayCaption() {
        val status = JSONObject("""{"idstr":"1","url_struct":[{"url_type":39,"url_title":"生日快乐"}],"page_info":{
            "page_pic":{"image_url":"https://wx1.sinaimg.cn/large/face.png","width":200,"height":800},
            "card_background_url":"https://wx1.sinaimg.cn/large/card.jpg",
            "card_info":{"pic_info":{"pic_middle":{"width":1280,"height":720}}}
        }}""")
        val media = parsePost(status).images.single()
        assertEquals(1280, media.width)
        assertEquals(720, media.height)
        assertEquals("https://wx1.sinaimg.cn/large/card.jpg", media.background)
        assertEquals("生日快乐", media.birthdayCaption())
        val merged = mergeStatusMedia(listOf(media), listOf(media.copy(background = "", width = 200, height = 800))).single()
        assertEquals(1280, merged.width)
        assertEquals("", media.copy(title = "会员荣誉").birthdayCaption())
    }

    @Test fun automaticCardPrefersOfficialForegroundAndKeepsItThroughPartialHydration() {
        val caption = "今天是我的生日09月29日，来祝福我吧~"
        val post = parsePost(JSONObject("""{"idstr":"921","text_raw":"留言 http://t.cn/birthday",
            "url_struct":[{"url_type":39,"page_id":"other","url_title":"别的卡片"},
                {"url_type":39,"page_id":"birthday","url_title":"$caption","short_url":"http://t.cn/birthday","card_image_url":"https://example.invalid/flattened.png"}],
            "page_info":{"type":"23","object_type":"webpage","page_id":"birthday","page_pic":"https://example.invalid/flattened.png",
                "card_info":{"pic_url":"https://example.invalid/foreground.png","page_info":{"pic_info":{"pic_big":{
                    "url":"https://example.invalid/background.png","width":"854","height":"480"}}}}}}"""))
        val card = post.images.single()
        assertEquals("https://example.invalid/foreground.png", card.url)
        assertEquals("https://example.invalid/background.png", card.background)
        assertEquals(854, card.width)
        assertEquals(480, card.height)
        assertEquals(caption, card.birthdayCaption())
        assertEquals("留言", post.text)
        assertEquals(card, Post.restore(post.snapshot()).images.single())
        val incomplete = card.copy(url = "https://example.invalid/flattened.png", width = 16, height = 9, background = "", title = "")
        assertEquals(card, mergeStatusMedia(post.images, listOf(incomplete)).single())
        assertEquals("", card.copy(title = "祝贺获得金牌").birthdayCaption())
    }

    @Test fun galleryZoomCyclesThroughFlutterScales() {
        assertEquals(2.5f, galleryDoubleTapScale(1f, false), 0f)
        assertEquals(3.5f, galleryDoubleTapScale(1f, true), 0f)
        assertEquals(6f, galleryDoubleTapScale(3.5f, true), 0f)
        assertEquals(1f, galleryDoubleTapScale(6f, false), 0f)
    }

    @Test fun galleryDoubleTapOutsideDisplayedImageUsesViewportCenter() {
        val viewport = androidx.compose.ui.geometry.Size(1000f, 1000f)
        val image = androidx.compose.ui.geometry.Size(500f, 1000f)
        assertEquals(androidx.compose.ui.geometry.Offset.Zero,
            galleryDoubleTapFocus(viewport, image, 1f, androidx.compose.ui.geometry.Offset.Zero, 0f, androidx.compose.ui.geometry.Offset(100f, 500f)))
        assertEquals(androidx.compose.ui.geometry.Offset(-100f, 0f),
            galleryDoubleTapFocus(viewport, image, 1f, androidx.compose.ui.geometry.Offset.Zero, 0f, androidx.compose.ui.geometry.Offset(400f, 500f)))
        assertEquals(androidx.compose.ui.geometry.Offset.Zero,
            galleryDoubleTapFocus(viewport, androidx.compose.ui.geometry.Size(3000f, 1000f), 1f,
                androidx.compose.ui.geometry.Offset.Zero, 0f, androidx.compose.ui.geometry.Offset(500f, 100f)))
    }

    @Test fun galleryLongImageUsesFullSourceAndPhysicalScreenPlane() {
        val media = Media("https://wx1.sinaimg.cn/large/long.jpg", width = 1000, height = 5000,
            preview = "https://wx1.sinaimg.cn/bmiddle/long.jpg")
        assertEquals(media.url, media.galleryPreviewUrl())
        assertEquals("https://wx1.sinaimg.cn/orj960/long.jpg", media.copy(height = 1000).galleryPreviewUrl())
        val screen = androidx.compose.ui.geometry.Rect(0f, 140f, 1260f, 2940f)
        val full = galleryImagePlane(screen, androidx.compose.ui.geometry.Size(1000f, 5000f), crop = false)
        assertEquals(140f, full.top, .01f)
        assertEquals(2940f, full.bottom, .01f)
        assertEquals(630f, full.center.x, .01f)
    }

    @Test fun previewsUpgradeOnlyImageCdnVariantsAndKeepSignedQueriesAndAnimation() {
        assertEquals("https://wx1.sinaimg.cn/orj960/a.jpg?token=a%2Fb#part", highQualityPreviewUrl("https://wx1.sinaimg.cn/bmiddle/a.jpg?token=a%2Fb#part"))
        assertEquals("https://wx1.sinaimg.cn/orj960/a.jpg", highQualityPreviewUrl("https://wx1.sinaimg.cn/orj360/a.jpg"))
        listOf("https://wx1.sinaimg.cn/mw2000/a.jpg", "https://wx1.sinaimg.cn/large/a.jpg", "https://wx1.sinaimg.cn/thumbnail/a.gif",
            "https://wx1.sinaimg.cn.evil.test/thumbnail/a.jpg", "https://upload.api.weibo.com/2/mss/msget?fid=a", "https://user@wx1.sinaimg.cn/thumbnail/a.jpg").forEach {
            assertEquals(it, highQualityPreviewUrl(it))
        }
        val source = org.json.JSONObject("""{"large":{"url":"https://wx1.sinaimg.cn/large/a.jpg"},"bmiddle":{"url":"https://wx1.sinaimg.cn/bmiddle/a.jpg"}}""")
        assertEquals("https://wx1.sinaimg.cn/large/a.jpg", pictureMedia(source, "https://wx1.sinaimg.cn/large/a.jpg").preview)
        val long = Media(width = 1000, height = 10000)
        val size = previewDecodeSize(long, 600, 600, false)
        assertTrue(size.width >= 500)
        assertTrue(size.width.toLong() * size.height <= 3_000_000L)
        assertEquals(androidx.compose.ui.unit.IntSize(180, 180), previewDecodeSize(Media(width = 2000, height = 2000), 180, 180, false))
        assertEquals("02:05", videoTime(125000))
    }

    @Test fun galleryReturnCanReverseFromTheCurrentFrameAndWaitForHeldTouch() = runBlocking {
        val clock = androidx.compose.runtime.BroadcastFrameClock()
        val motion = GalleryOpeningMotion(kotlinx.coroutines.CoroutineScope(coroutineContext + clock), 0f)
        var closed = 0
        suspend fun frame(milliseconds: Long) {
            clock.sendFrame(milliseconds * 1_000_000)
            kotlinx.coroutines.yield()
        }
        motion.open()
        kotlinx.coroutines.yield()
        frame(0); frame(132)
        assertEquals(.4f, motion.position, .001f)
        motion.returnToSource { closed++ }
        frame(172)
        assertEquals(.2f, motion.position, .001f)
        motion.holdingGesture = true
        frame(222)
        assertEquals(0f, motion.position, .001f)
        assertEquals(0, closed)
        motion.open()
        motion.holdingGesture = false
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        kotlinx.coroutines.yield()
        frame(240); frame(405)
        assertEquals(.5f, motion.position, .001f)
        motion.finishOpening()
        assertEquals(0, closed)
    }
    @Test fun parsesOrderedMediaAndKeepsRepostSeparate() {
        val input = JSONObject("""{
          "idstr":"1234567890123456789","text":"Hello<br>world &amp; friends",
          "user":{"id":88,"screen_name":"Reader","profile_image_url":"http://images.example/avatar.jpg"},
          "pic_ids":["b","a"],"pic_infos":{"a":{"largest":{"url":"https://images.example/a.jpg"}},"b":{"largest":{"url":"https://images.example/b.jpg"}}},
          "retweeted_status":{"id":"90","text_raw":"Quoted text","user":{"screen_name":"Other"},"pic_ids":["quote"]}
        }""")
        val post = parsePost(input)
        assertEquals("1234567890123456789", post.id)
        assertEquals("https://images.example/avatar.jpg", post.avatar)
        assertEquals(listOf("https://images.example/b.jpg", "https://images.example/a.jpg"), post.images.map { it.url })
        assertTrue(post.text.contains("world & friends"))
        assertEquals(1, post.repost!!.images.size)
        assertEquals("Quoted text", post.repost.text)
    }
    @Test fun savedContentRoundTripsIncludingMediaAndQuotedPost() {
        PreviewContent.posts.forEach { assertEquals(it, Post.restore(JSONObject(it.snapshot().toString()))) }
    }
    @Test fun paginationDeduplicatesByIdentityWithoutReordering() {
        val first = PreviewContent.posts[0]; val second = PreviewContent.posts[1]
        assertEquals(listOf(first, second), mergePosts(listOf(first), listOf(first.copy(text = "changed"), second)))
        assertEquals(listOf(first, second), mergePosts(listOf(first, second), emptyList()))
        assertTrue(canContinuePage("0", "123", true))
        assertFalse(canContinuePage("123", "123", true))
        assertFalse(canContinuePage("123", "456", false))
        listOf("0", "-1", "", "null").forEach { assertFalse(canContinuePage("123", it, true)) }
        // A refresh starts a new traversal even if its first cursor matches an earlier traversal.
        assertTrue(canContinuePage("0", "123", true))
    }
    @Test fun imageUrlsCannotOpenLocalFilesOrContainCredentials() {
        listOf("file:///sdcard/private", "javascript:alert(1)", "https://secret@example.com/image", "content://local/photo").forEach { assertEquals("", secureImage(it)) }
        assertEquals("https://example.com/image", secureImage("//example.com/image"))
    }
    @Test fun invalidCookiesAreRejectedBeforeAnyRequest() = runBlocking {
        listOf("", "SUB=ok\r\nX-Injected: true", "SUB=" + "a".repeat(32769)).forEach {
            try { Repository().importWebSession(it, null); fail("Invalid credentials accepted") } catch (_: IllegalArgumentException) { }
        }
    }
    @Test fun paddedBareSubAndLowercaseHeadersUseTheSameVerifiedCookie() = runBlocking {
        val repository = sessionRepository { request ->
            assertEquals("SUB=_2Atest==", request.header("Cookie"))
            """{"ok":1,"data":{"islogin":true,"uid":"123"}}"""
        }
        assertEquals(VerifiedWebSession("SUB=_2Atest==", false, "123"), repository.importWebSession("_2Atest==", null))
        assertEquals(VerifiedWebSession("SUB=_2Atest==", false, "123"), repository.verifyWebSession("123", "sub=_2Atest=="))
    }
    @Test fun accountVerificationRequiresAuthenticatedIdentity() {
        assertEquals("123", authenticatedUid(JSONObject("""{"data":{"login":true,"uid":"123"}}""")))
        assertEquals("456", authenticatedUid(JSONObject("""{"data":{"user":{"id":456}}}""")))
        assertNull(authenticatedUid(JSONObject("""{"data":{"login":false,"uid":"123","user":{"id":123}}}""")))
        assertNull(authenticatedUid(JSONObject("""{"uid":"123"}""")))
        assertNull(authenticatedUid(JSONObject("""{"data":{"login":true,"uid":"0"}}""")))
    }

    @Test fun nativeLoginTriesAlternateDesktopConfig() = runBlocking {
        val requests = mutableListOf<String>()
        val repository = sessionRepository { request ->
            requests += request.url.encodedPath
            if (request.url.encodedPath == "/ajax/statuses/config")
                """{"data":{"islogin":"True","user":{"uid":123}}}"""
            else """{"data":{"islogin":false}}"""
        }

        assertEquals(VerifiedWebSession("SUB=test", false, "123"), repository.verifyWebSession("123", "SUB=test"))
        assertEquals(listOf("/ajax/getSpaConfig", "/ajax/config/getconfig", "/ajax/statuses/config"), requests)
    }

    @Test fun nativeLoginVerifiesMobileOnlySessionWithMobileHeaders() = runBlocking {
        val repository = sessionRepository { request ->
            if (request.url.host == "m.weibo.cn" &&
                request.header("User-Agent")?.contains("iPhone") == true &&
                request.header("Referer") == "https://m.weibo.cn/" &&
                request.header("X-XSRF-TOKEN") == "test=token"
            ) """{"data":{"login":true,"uid":"123"}}"""
            else """{"ok":-100}"""
        }

        val cookie = "SUB=test; XSRF-TOKEN=test%3Dtoken"
        assertEquals(VerifiedWebSession(cookie, true, "123"), repository.verifyWebSession("123", cookie))
    }

    @Test fun firstCookieImportUsesVerifiedMobileAccountAfterDesktop404() = runBlocking {
        val requests = mutableListOf<String>()
        val repository = sessionRepository(status = { if (it.url.host == "weibo.com") 404 else 200 }) { request ->
            requests += request.url.encodedPath
            if (request.url.host == "m.weibo.cn") """{"ok":1,"data":{"login":true,"uid":"123"}}""" else "{}"
        }
        assertEquals(VerifiedWebSession("SUB=test", true, "123"), repository.importWebSession("SUB=test", null))
        assertEquals(listOf("/ajax/getSpaConfig", "/ajax/config/getconfig", "/ajax/statuses/config", "/api/config"), requests)
    }

    @Test fun cookieImportKeepsFirstCookieAndCanVerifyPersonalDesktopGroup() = runBlocking {
        val repository = sessionRepository { request ->
            assertEquals("SUB=first; XSRF-TOKEN=test", request.header("Cookie"))
            when (request.url.encodedPath) {
                "/ajax/feed/allGroups" -> """{"ok":1,"groups":[{"group":[{"gid":"102803"},{"gid":"11000123"}]}]}"""
                else -> """{"data":{"login":false}}"""
            }
        }
        assertEquals(VerifiedWebSession("SUB=first; XSRF-TOKEN=test", false, "123"),
            repository.importWebSession("SUB=first; sub=second; XSRF-TOKEN=test", null))
        assertTrue(runCatching { repository.importWebSession("SUB=first; XSRF-TOKEN=test", "999") }
            .exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun cookieImportNeedsPrivateFeedEvidenceWhenOnlyProfileReturnsUid() = runBlocking {
        var feedAvailable = false
        val repository = sessionRepository { request ->
            when (request.url.encodedPath) {
                "/ajax/profile/detail" -> """{"ok":1,"data":{"verified_url":"https://weibo.com/verify?uid=123"}}"""
                "/ajax/feed/friendstimeline" -> if (feedAvailable) """{"statuses":[{"idstr":"1"}]}""" else """{"statuses":[]}"""
                else -> """{"data":{"login":false}}"""
            }
        }
        assertTrue(runCatching { repository.importWebSession("SUB=test", null) }.exceptionOrNull() is java.io.IOException)
        feedAvailable = true
        assertEquals(VerifiedWebSession("SUB=test", false, "123"), repository.importWebSession("SUB=test", null))
    }

    @Test fun nativeLoginRejectsDifferentAccountEvenWhenOtherEndpointsMatch() = runBlocking {
        val repository = sessionRepository { request ->
            val uid = if (request.url.encodedPath in setOf("/ajax/getSpaConfig", "/ajax/config/getconfig")) "456" else "123"
            """{"data":{"login":true,"uid":"$uid"}}"""
        }

        val failure = runCatching { repository.verifyWebSession("123", "SUB=test") }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertFalse(repository.mobileOnly)
    }

    @Test fun nativeLoginDoesNotTrustMobileUserWithoutLoginFlag() = runBlocking {
        val repository = sessionRepository { request ->
            if (request.url.host == "m.weibo.cn") """{"data":{"user":{"id":"123"}}}"""
            else """{"ok":-100}"""
        }

        assertNull(repository.verifyWebSession("123", "SUB=test"))
        assertFalse(repository.mobileOnly)
    }

    @Test fun nativeLoginKeepsDesktopAndMobileCookiesInTheirOwnDomains() = runBlocking {
        val requests = mutableListOf<Pair<String, String?>>()
        val repository = sessionRepository { request ->
            requests += request.url.host to request.header("Cookie")
            if (request.url.host == "m.weibo.cn" && request.header("Cookie") == "SUB=mobile")
                """{"data":{"login":true,"uid":"123"}}"""
            else """{"ok":-100}"""
        }

        assertEquals(
            VerifiedWebSession("SUB=mobile", true, "123"),
            repository.verifyWebSession("123", "SUB=desktop", "SUB=desktop", "SUB=mobile")
        )
        assertEquals(
            listOf("weibo.com" to "SUB=desktop", "weibo.com" to "SUB=desktop", "weibo.com" to "SUB=desktop", "weibo.com" to "SUB=desktop", "weibo.com" to "SUB=desktop", "m.weibo.cn" to "SUB=mobile"),
            requests
        )
    }

    @Test fun absentWebCookieSkipsWebRequests() = runBlocking {
        val repository = sessionRepository { fail("No browser request without a cookie"); "{}" }
        assertNull(repository.verifyWebSession("123", ""))
    }

    @Test fun webRecoverySkipsAnotherAccountsCandidateAndUsesVerifiedMobileCookie() = runBlocking {
        val requests = mutableListOf<Pair<String, String?>>()
        val repository = sessionRepository { request ->
            val cookie = request.header("Cookie")
            requests += request.url.host to cookie
            when (cookie) {
                "SUB=wrong" -> """{"data":{"login":true,"uid":"999"}}"""
                "SUB=mobile" -> """{"data":{"login":true,"uid":"123"}}"""
                else -> """{"ok":-100}"""
            }
        }
        val credentials = mapOf("uid" to "123", "desktopCookie" to "SUB=wrong", "mobileCookie" to "SUB=mobile")
        assertEquals(VerifiedWebSession("SUB=mobile", true, "123"), repository.recoverWebSession("123", "SUB=old", false, credentials))
        assertTrue(requests.contains("weibo.com" to "SUB=wrong"))
        assertEquals(listOf("m.weibo.cn"), requests.filter { it.second == "SUB=mobile" }.map { it.first })
        requests.clear()
        assertNull(repository.recoverWebSession("456", "", false, credentials))
        assertTrue(requests.isEmpty())
    }

    @Test fun browserCookiesMustMatchBothTheDomainAndActiveAccount() = runBlocking {
        val requests = mutableListOf<Pair<String, String?>>()
        val repository = sessionRepository { request ->
            requests += request.url.host to request.header("Cookie")
            val uid = if (request.url.host == "weibo.com") "999" else "123"
            """{"ok":1,"data":{"login":true,"uid":"$uid"}}"""
        }
        val recovered = repository.recoverWebSession("123", "", false, null,
            browserDesktop = "SUB=other-account", browserMobile = "SUB=same-account")
        assertEquals(VerifiedWebSession("SUB=same-account", true, "123"), recovered)
        assertEquals(listOf("weibo.com" to "SUB=other-account", "m.weibo.cn" to "SUB=same-account"), requests)
    }

    @Test fun shortLinksResolveWithoutAccountCredentialsAndLocationsRequireAnExactId() = runBlocking {
        val api = ApiClient()
        val requests = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(301).message("Redirect")
                .header("Location", "http://weibo.com/p/1001018008644030000000000")
                .body("".toResponseBody()).build()
        }.build()
        ApiClient::class.java.getDeclaredField("client").apply { isAccessible = true }.set(api, client)
        assertNull(api.shortLinkTarget("https://t.cn.example.com/R2WxEin"))
        assertEquals("https://weibo.com/p/1001018008644030000000000", api.shortLinkTarget("https://t.cn/R2WxEin"))
        assertNull(requests.single().header("Cookie"))

        val repository = sessionRepository { request ->
            assertEquals("/ajax/statuses/place", request.url.encodedPath)
            assertEquals("深圳市", request.url.queryParameter("q"))
            """{"ok":1,"data":{"pois":[{"poiid":"B20912345678","title":"深圳乐高乐园"},{"poiid":"8008644030000000000","title":"深圳"}]}}"""
        }
        assertEquals("深圳", repository.linkedPlace("SUB=active", "8008644030000000000", listOf("深圳市")).optString("title"))
    }

    @Test fun placeLinksParseContainersAndLoadLocationPosts() = runBlocking {
        assertEquals("B2094750D66CAAFE419B", placePageId("100101B2094750D66CAAFE419B"))
        assertEquals("B2094750D66CAAFE419B", placePageId("1022:100101B2094750D66CAAFE419B_-_feed"))
        assertEquals("place:B2094750D66CAAFE419B", officialWebRoute("https://weibo.com/p/100101B2094750D66CAAFE419B"))
        assertEquals("place:B2094750D66CAAFE419B", officialWebRoute("https://m.weibo.cn/p/index?containerid=100101B2094750D66CAAFE419B"))
        val linkObj = JSONObject().put("short_url", "http://t.cn/Ryh639r")
            .put("ori_url", "sinaweibo://pageinfo?containerid=100101B2094750D66CAAFE419B")
            .put("url_title", "示例地点")
        assertEquals("B2094750D66CAAFE419B", linkPlaceId(linkObj))
        assertTrue(isPlaceLink(linkObj))

        val normalized = normalizedLinks(JSONObject("""{"url_objects":[{"url_ori":"http://t.cn/Ryh639r","page_id":"100101B2094750D66CAAFE419B","ori_url":"sinaweibo://pageinfo?containerid=100101B2094750D66CAAFE419B","info":{"title":"示例地点","url_type_pic":"https://h5.sinaimg.cn/upload/2015/09/25/3/timeline_card_small_location.png"}}]}""")).single()
        assertEquals("100101B2094750D66CAAFE419B", normalized.optString("page_id"))
        assertEquals("B2094750D66CAAFE419B", linkPlaceId(normalized))

        assertEquals("https://weibo.com/p/100101B2094750D66CAAFE419B?feed_sort=filter%3Dcheckin%2C3&feed_filter=filter%3Dcheckin%2C3", placeWebUrl("B2094750D66CAAFE419B"))
        assertEquals("https://m.weibo.cn/p/index?containerid=100101B2094750D66CAAFE419B", placeWebUrl("B2094750D66CAAFE419B", mobile = true))

        val bigPipe = """<html><script>FM.view({"domid":"Pl_Core_MixedFeed__4","html":"<div action-type=\"feed_list_item\" mid=\"5100000000000099\"></div><div action-type=\"feed_list_item\" mid=\"5100000000000098\"></div>"})</script></html>"""
        val (extractedMids, detectedPl) = extractPlaceBigPipe(bigPipe)
        assertEquals(listOf("5100000000000099", "5100000000000098"), extractedMids)
        assertEquals("Pl_Core_MixedFeed__4", detectedPl)

        val desktopRepo = sessionRepository { request ->
            when (request.url.encodedPath) {
                "/p/100101B2094750D66CAAFE419B" -> bigPipe
                "/ajax/statuses/show" -> {
                    val mid = request.url.queryParameter("id").orEmpty()
                    """{"idstr":"$mid","text_raw":"场馆签到 $mid","user":{"idstr":"1","screen_name":"明信片旅行"}}"""
                }
                "/p/aj/v6/mblog/mbloglist" -> {
                    assertEquals("Pl_Core_MixedFeed__4", request.url.queryParameter("pl_name"))
                    """{"code":"100000","data":"<div action-type=\"feed_list_item\" mid=\"5100000000000097\"></div>"}"""
                }
                else -> """{"ok":0}"""
            }
        }
        val desktopPage1 = desktopRepo.placePosts("SUB=active", "B2094750D66CAAFE419B", 1)
        assertEquals(listOf("5100000000000099", "5100000000000098"), desktopPage1.page.items.map(Post::id))
        assertEquals("Pl_Core_MixedFeed__4", desktopPage1.plName)
        val desktopPage2 = desktopRepo.placePosts("SUB=active", "B2094750D66CAAFE419B", 2, desktopPage1.plName)
        assertEquals(listOf("5100000000000097"), desktopPage2.page.items.map(Post::id))

        val mobileRepo = sessionRepository { request ->
            assertEquals("m.weibo.cn", request.url.host)
            assertEquals("/api/container/getIndex", request.url.encodedPath)
            assertEquals("100101B2094750D66CAAFE419B", request.url.queryParameter("containerid"))
            """{"ok":1,"data":{"pageInfo":{"page_title":"示例地点","desc":"北京市朝阳区"},"cards":[{"card_type":9,"mblog":{"idstr":"5100000000000001","text_raw":"打卡","user":{"idstr":"1","screen_name":"旅行者"}}}]}}"""
        }.apply { mobileOnly = true }
        val mobileResult = mobileRepo.placePosts("SUB=active", "B2094750D66CAAFE419B", 1)
        assertEquals("示例地点", mobileResult.info?.optString("title"))
        assertEquals(listOf("5100000000000001"), mobileResult.page.items.map(Post::id))

        val checkinFallback = sessionRepository(
            status = { if (it.url.queryParameter("containerid") == "100101B2094750D66CAAFE419B") 432 else 200 },
            body = { request ->
                assertEquals("m.weibo.cn", request.url.host)
                assertEquals("/api/container/getIndex", request.url.encodedPath)
                assertEquals("1", request.header("MWeibo-Pwa"))
                if (request.url.queryParameter("containerid") == "100101B2094750D66CAAFE419B") ""
                else {
                    assertEquals("2306570042B2094750D66CAAFE419B", request.url.queryParameter("containerid"))
                    """{"ok":1,"data":{"pageInfo":{"page_title":"惠州奥体"},"cards":[{"card_type":9,"mblog":{"idstr":"5100000000000002","text_raw":"打卡微博","user":{"idstr":"2","screen_name":"路人"}}}]}}"""
                }
            },
        ).apply { mobileOnly = true }
        val checkinResult = checkinFallback.placePosts("SUB=active", "B2094750D66CAAFE419B", 1)
        assertEquals(listOf("5100000000000002"), checkinResult.page.items.map(Post::id))
        assertEquals("惠州奥体", checkinResult.info?.optString("title"))

        val (rawMids, _) = extractPlaceBigPipe("""<script>window.x='bad';FM.view({broken:mid=\"5100000000000088\"})</script>""")
        assertEquals(listOf("5100000000000088"), rawMids)

        val blocked = sessionRepository(status = { 432 }, body = { "" })
        val failure = try {
            blocked.placePosts("SUB=active", "B2094750D66CAAFE419B", 1)
            null
        } catch (e: java.io.IOException) { e }
        assertNotNull(failure)
        assertFalse("must not misreport endpoint restriction as login expiration: ${failure?.message}",
            failure!!.message.orEmpty().contains("会话失效") || failure.message.orEmpty().contains("重新登录"))
        assertTrue(failure.message.orEmpty().contains("432"))
        assertTrue(failure.message.orEmpty().contains("桌面页"))

        val auxRepo = sessionRepository { request ->
            assertEquals("SUB=full-web; SUBP=full-p", request.header("Cookie"))
            when (request.url.encodedPath) {
                "/p/100101B2094750D66CAAFE419B" -> bigPipe
                "/ajax/statuses/show" -> {
                    val mid = request.url.queryParameter("id").orEmpty()
                    """{"idstr":"$mid","text_raw":"辅助会话 $mid","user":{"idstr":"1","screen_name":"跑友"}}"""
                }
                else -> """{"ok":0}"""
            }
        }
        val auxResult = auxRepo.placePosts("SUB=native-short", "B2094750D66CAAFE419B", 1, auxCookie = "SUB=full-web; SUBP=full-p")
        assertEquals(listOf("5100000000000099", "5100000000000098"), auxResult.page.items.map(Post::id))

        val ssoRedirect = Repository()
        val ssoClient = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(302).message("Found")
                .header("Location", "https://login.sina.com.cn/sso/logout.php")
                .body("".toResponseBody()).build()
        }.build()
        ApiClient::class.java.getDeclaredField("client").apply { isAccessible = true }.set(ssoRedirect.api, ssoClient)
        val ssoErr = try {
            ssoRedirect.placePosts("SUB=native-short", "B2094750D66CAAFE419B", 1)
            null
        } catch (e: java.io.IOException) { e }
        assertTrue(ssoErr?.message.orEmpty().contains("辅助网页 Cookie"))

        val auxExpiredErr = try {
            ssoRedirect.placePosts("SUB=native-short", "B2094750D66CAAFE419B", 1, auxCookie = "SUB=old-web")
            null
        } catch (e: java.io.IOException) { e }
        assertTrue(auxExpiredErr?.message.orEmpty().contains("已失效"))

        val feedFallbackRepo = sessionRepository { request ->
            if (request.url.encodedPath == "/ajax/feed/friendstimeline" && request.header("Cookie") == "SUB=aux-web; SUBP=aux-p") {
                """{"ok":1,"statuses":[{"idstr":"5100000000000123","text_raw":"回退关注流","user":{"idstr":"1","screen_name":"作者"}}]}"""
            } else """{"ok":0}"""
        }
        val fallbackFeed = feedFallbackRepo.feed("", "0", 1, ownerUid = "1", fallbackCookie = "SUB=aux-web; SUBP=aux-p")
        assertEquals(listOf("5100000000000123"), fallbackFeed.items.map(Post::id))

        val legacyRecoverRepo = sessionRepository { request ->
            if (request.url.encodedPath == "/ajax/getSpaConfig" && request.header("Cookie") == "SUB=legacy-good") {
                """{"ok":1,"data":{"uid":"123","isNormal":true,"user":{"idstr":"123"}}}"""
            } else """{"ok":0}"""
        }
        val recovered = legacyRecoverRepo.recoverWebSession(
            uid = "123",
            saved = "",
            savedMobile = false,
            nativeSession = mapOf("uid" to "123", "desktopCookie" to "SUB=stale-desktop", "cookie" to "SUB=legacy-good"),
        )
        assertEquals(VerifiedWebSession("SUB=legacy-good", false, "123"), recovered)

        val lazyHtml = """<html><script>FM.view({"domid":"Pl_Core_MixedFeed__17","html":"<div onclick=\"f({a:1})\" node-type=\"lazyload\" action-data=\"domain_op=100101&feed_type=1&tab=home\"></div>"})</script></html>"""
        val parsedLazy = parsePlaceBigPipe(lazyHtml)
        assertEquals("Pl_Core_MixedFeed__17", parsedLazy.plName)
        assertEquals("1", parsedLazy.lazyParams["feed_type"])
        assertEquals("100101", parsedLazy.lazyParams["domain_op"])

        val schemeRepo = sessionRepository { request ->
            when {
                request.url.host == "m.weibo.cn" && request.url.queryParameter("containerid") == "100101B2094750D66CAAFE419B" ->
                    """{"ok":1,"data":{"cards":[{"scheme":"https://m.weibo.cn/p/index?containerid=100101B2094750D66CAAFE419B_-_weibofeed"}]}}"""
                request.url.host == "m.weibo.cn" && request.url.queryParameter("containerid") == "100101B2094750D66CAAFE419B_-_weibofeed" ->
                    """{"ok":1,"data":{"cards":[{"mblog":{"idstr":"5100000000000188","text":"此地微博动态","user":{"idstr":"1","screen_name":"路人"}}}]}}"""
                else -> """{"ok":0}"""
            }
        }
        val schemeResult = schemeRepo.placePosts("SUB=active", "B2094750D66CAAFE419B", 1)
        assertEquals(listOf("5100000000000188"), schemeResult.page.items.map(Post::id))

        val tabbed = sessionRepository { request ->
            when (request.url.queryParameter("containerid")) {
                "100101B2094750D66CAAFE419B" -> """{"ok":1,"data":{"pageInfo":{"page_title":"惠州·惠州奥林匹克体育场"},"tabsInfo":{"tabs":[{"title":"动态","tab_type":"feed","containerid":"100101B2094750D66CAAFE419B_-_feed"}]},"cards":[]}}"""
                "100101B2094750D66CAAFE419B_-_feed" -> """{"ok":1,"data":{"cards":[{"card_type":9,"mblog":{"idstr":"5100000000000003","text_raw":"场馆动态","user":{"idstr":"3","screen_name":"观众"}}}]}}"""
                else -> """{"ok":0}"""
            }
        }.apply { mobileOnly = true }
        val tabbedResult = tabbed.placePosts("SUB=active", "B2094750D66CAAFE419B", 1)
        assertEquals(listOf("5100000000000003"), tabbedResult.page.items.map(Post::id))
        assertEquals("惠州·惠州奥林匹克体育场", tabbedResult.info?.optString("title"))

        val outer = parsePost(JSONObject("""{"idstr":"1","text_raw":"转发","url_struct":[{"short_url":"http://t.cn/Ryh639r","page_id":"100101B2094750D66CAAFE419B","url_title":"惠州·惠州奥林匹克体育场"}]}"""))
        val inner = parsePost(JSONObject("""{"idstr":"2","text_raw":"原文 http://t.cn/Ryh639r","url_struct":[{"short_url":"http://t.cn/Ryh639r","url_title":""}]}"""))
        val merged = inheritOuterLinks(outer, inner)
        assertEquals("惠州·惠州奥林匹克体育场", merged.data.optJSONArray("url_struct")?.getJSONObject(0)?.optString("url_title"))
        val retained = retainStatusShortLinks(merged, inner)
        assertEquals("惠州·惠州奥林匹克体育场", retained.data.optJSONArray("url_struct")?.getJSONObject(0)?.optString("url_title"))
    }

    private fun sessionRepository(status: (Request) -> Int = { 200 }, body: (Request) -> String): Repository {
        val repository = Repository()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status(request)).message("Test response")
                .body(body(request).toResponseBody()).build()
        }.build()
        ApiClient::class.java.getDeclaredField("client").apply { isAccessible = true }.set(repository.api, client)
        return repository
    }
}
