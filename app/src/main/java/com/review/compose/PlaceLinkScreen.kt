package com.review.compose

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.IOException

internal fun placeRegionCode(id: String): String? = Regex("80086([1-9][0-9]{5})0{8}")
    .matchEntire(id)?.groupValues?.get(1)

internal suspend fun placeRegionName(context: Context, id: String): String {
    val code = placeRegionCode(id) ?: return ""
    return withContext(Dispatchers.IO) {
        context.assets.open("place_regions.tsv").bufferedReader().useLines { rows ->
            rows.firstOrNull { it.startsWith("$code\t") }?.substringAfter('\t').orEmpty()
        }
    }
}

internal fun placeWebUrl(id: String, mobile: Boolean = false): String =
    if (mobile) "https://m.weibo.cn/p/index?containerid=100101$id"
    else "https://weibo.com/p/100101$id?feed_sort=filter%3Dcheckin%2C3&feed_filter=filter%3Dcheckin%2C3"

private fun cleanPlaceHint(raw: String): String = raw.trim().removePrefix("📍").trim().takeIf {
    it.length in 2..80 && it !in setOf("网页链接", "微博", "地点", "地理位置", "查看地点") && !it.contains("://")
}.orEmpty()

internal data class PlaceFeedResult(val page: Page<Post>, val info: JSONObject? = null, val plName: String? = null)

private val placeMidPattern = Regex("^[0-9]{8,24}$")

internal fun extractPlaceBigPipe(html: String): Pair<List<String>, String?> {
    val doc = Jsoup.parse(html)
    val mids = mutableListOf<String>()
    var detectedPl: String? = null
    for (script in doc.select("script")) {
        val body = script.data()
        val start = body.indexOf("FM.view(")
        val end = body.lastIndexOf(')')
        if (start < 0 || end <= start + 8) continue
        val obj = runCatching { JSONObject(body.substring(start + 8, end).trim()) }.getOrNull() ?: continue
        val domId = obj.optString("domid")
        val fragment = obj.optString("html")
        if (fragment.isBlank()) continue
        if (domId.contains("MixedFeed", ignoreCase = true) || fragment.contains("feed_list_item")) {
            val found = Jsoup.parseBodyFragment(fragment).select("[action-type=feed_list_item][mid], [mid]")
                .map { it.attr("mid").trim() }
                .filter(placeMidPattern::matches)
            if (found.isNotEmpty()) {
                if (detectedPl == null && domId.contains("MixedFeed", ignoreCase = true)) detectedPl = domId
                mids += found
            }
        }
    }
    if (mids.isEmpty()) {
        doc.select("[action-type=feed_list_item][mid], [mid]").forEach { el ->
            val mid = el.attr("mid").trim()
            if (placeMidPattern.matches(mid)) mids += mid
        }
    }
    return mids.distinct().take(20) to detectedPl
}

internal fun placeInfoFrom(root: JSONObject, id: String): JSONObject? {
    val data = root.optJSONObject("data") ?: root
    val info = data.optJSONObject("pageInfo") ?: root.optJSONObject("pageInfo")
        ?: data.optJSONObject("cardlistInfo") ?: return null
    val title = info.optString("page_title").ifBlank {
        info.optString("title_top").ifBlank {
            info.optString("title").ifBlank { info.optString("name") }
        }
    }.removePrefix("📍").trim()
    if (title.isBlank()) return null
    val extra = info.optJSONArray("desc_more")?.let { array ->
        (0 until array.length()).mapNotNull { array.optString(it).trim().takeIf(String::isNotBlank) }.joinToString(" · ")
    }.orEmpty()
    val address = info.optString("address").ifBlank { info.optString("desc") }.ifBlank { extra }.trim()
    rememberPlaceTitle(id, title)
    return JSONObject().put("poiid", id).put("title", title).apply {
        if (address.isNotBlank() && address != title) put("address", address)
        val checkins = info.optLong("checkin_user_num").takeIf { it > 0 }
            ?: info.optLong("checkin_num").takeIf { it > 0 }
        if (checkins != null) put("checkin_user_num", checkins)
    }
}

private fun placeFeedTabContainers(root: JSONObject, currentContainer: String): List<String> {
    val data = root.optJSONObject("data") ?: root
    val tabs = data.optJSONObject("tabsInfo")?.optJSONArray("tabs") ?: return emptyList()
    return tabs.objects().mapNotNull { tab ->
        val cid = tab.optString("containerid").trim()
        val type = tab.optString("tab_type").lowercase()
        val title = tab.optString("title")
        if (cid.isBlank() || cid == currentContainer) null
        else if (type in setOf("feed", "weibo", "all", "checkin") || title.contains("动态") || title.contains("微博") || title.contains("签到")) cid
        else cid
    }.distinct().take(2)
}

private fun placeStatuses(root: JSONObject, depth: Int = 0): List<JSONObject> {
    if (depth >= 7) return emptyList()
    val found = mutableListOf<JSONObject>()
    fun addStatus(item: JSONObject) {
        val statusId = item.optString("idstr").ifBlank { item.optString("mid").ifBlank { item.optString("id") } }
        if (statusId.isNotBlank()) found += item
    }
    root.optJSONObject("mblog")?.let(::addStatus)
    root.optJSONArray("statuses").objects().forEach(::addStatus)
    root.optJSONObject("data")?.let { found += placeStatuses(it, depth + 1) }
    for (key in listOf("cards", "card_group")) {
        root.optJSONArray(key).objects().forEach { found += placeStatuses(it, depth + 1) }
    }
    return found.distinctBy { it.optString("mid").ifBlank { it.optString("idstr").ifBlank { it.optString("id") } } }
}

private fun placeMobileHeaders(containerId: String): Map<String, String> = mapOf(
    "MWeibo-Pwa" to "1",
    "Referer" to "https://m.weibo.cn/p/index?containerid=$containerId",
)

private suspend fun Repository.placeContainerJson(cookie: String, containerId: String, page: Int): JSONObject {
    val url = "${ApiClient.MOBILE}/api/container/getIndex"
    val scopedCookie = api.cookieFor(ApiClient.MOBILE, cookie)
    return ApiClient.requireSuccess(
        api.raw(
            url,
            scopedCookie,
            mapOf("containerid" to containerId, "page" to "$page"),
            extraHeaders = placeMobileHeaders(containerId),
        ).json()
    )
}

private suspend fun Repository.hydratePlaceMids(cookie: String, mids: List<String>): List<Post> {
    if (mids.isEmpty()) return emptyList()
    val rows = mutableListOf<JSONObject>()
    for (batch in mids.chunked(4)) {
        rows += coroutineScope {
            batch.map { mid ->
                async {
                    try {
                        get("/ajax/statuses/show", cookie, mapOf("id" to mid))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: IOException) {
                        null
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }
    return if (rows.isEmpty()) emptyList() else parsePosts(cookie, rows).distinctBy(Post::id)
}

/** Lightweight lookup for passive inline rendering; avoids nativeGet so it can never trip readRetryAt. */
internal suspend fun Repository.lookupPlaceTitle(cookie: String, id: String, queries: List<String>): String {
    if (!id.matches(Regex("[A-Za-z0-9]{8,48}"))) return ""
    cachedPlaceTitle(id).takeIf(String::isNotBlank)?.let { return it }
    if (cookie.isNotBlank() && !mobileOnly) {
        for (query in queries.filter(String::isNotBlank).distinct()) {
            try {
                picker(cookie, "place", query).map(::normalizePlace)
                    .firstOrNull { it.optString("poiid").equals(id, true) && it.optString("title").isNotBlank() }
                    ?.optString("title")?.takeIf(String::isNotBlank)?.let {
                        rememberPlaceTitle(id, it)
                        return it
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }
    for (containerId in listOf("100101$id", "2306570042$id")) {
        try {
            placeInfoFrom(placeContainerJson(cookie, containerId, 1), id)?.optString("title")
                ?.takeIf(String::isNotBlank)?.let { return it }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }
    return queries.firstOrNull(String::isNotBlank).orEmpty()
}

internal suspend fun Repository.linkedPlace(cookie: String, id: String, queries: List<String>): JSONObject {
    require(id.matches(Regex("[A-Za-z0-9]{8,48}"))) { "地点标识无效" }
    fun matching(items: List<JSONObject>) = items.map(::normalizePlace)
        .firstOrNull { it.optString("poiid").equals(id, true) && it.optString("title").isNotBlank() }
        ?.also { rememberPlaceTitle(id, it.optString("title")) }
    if (cookie.isNotBlank() && !mobileOnly) {
        for (query in queries.filter(String::isNotBlank).distinct()) {
            try {
                matching(picker(cookie, "place", query))?.let { return it }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }
    try {
        val native = nativeGet("place/pois/show", mapOf("poiid" to id))
        matching(listOfNotNull(native?.optJSONObject("data") ?: native))?.let { return it }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
    }
    for (containerId in listOf("100101$id", "2306570042$id")) {
        try {
            nativeGet("cardlist", mapOf("containerid" to containerId, "page" to "1"))
                ?.let { placeInfoFrom(it, id) }?.let { return it }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        try {
            placeInfoFrom(placeContainerJson(cookie, containerId, 1), id)?.let { return it }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }
    throw IOException("服务暂未返回这个地点的资料")
}

internal suspend fun Repository.placePosts(
    cookie: String,
    id: String,
    page: Int,
    plNameHint: String? = null,
): PlaceFeedResult {
    require(id.matches(Regex("[A-Za-z0-9]{8,48}"))) { "地点标识无效" }
    val containerId = "100101$id"
    val containers = listOf(containerId, "2306570042$id")
    var fallback: PlaceFeedResult? = null
    var lastDetail: String? = null
    fun record(result: PlaceFeedResult) {
        if (fallback == null || (fallback?.info == null && result.info != null)) fallback = result
    }
    fun noteError(e: Exception) {
        val detail = when (e) {
            is com.review.weiboauth.WeiboApi.ApiFailure -> {
                val code = e.responseCode?.takeIf { it.isNotBlank() && it != "none" }
                if (code != null) "原生接口 $code" else e.category
            }
            is ApiHttpFailure -> "HTTP ${e.status}"
            else -> e.message?.trim()?.take(48)?.takeIf {
                it.isNotBlank() && !it.contains("会话失效") && !it.contains("重新登录")
            }.orEmpty()
        }
        if (detail.isNotBlank()) lastDetail = detail
    }
    // 1. Desktop v6 BigPipe HTML & mbloglist — exact match for https://weibo.com/p/100101<id>
    if (!mobileOnly && cookie.isNotBlank()) {
        if (page == 1) {
            try {
                val html = api.raw(
                    "${ApiClient.DESKTOP}/p/$containerId",
                    cookie,
                    mapOf("feed_sort" to "filter=checkin,3", "feed_filter" to "filter=checkin,3"),
                    html = true,
                ).text
                val (mids, detectedPl) = withContext(Dispatchers.Default) { extractPlaceBigPipe(html) }
                if (mids.isNotEmpty()) {
                    val posts = hydratePlaceMids(cookie, mids)
                    if (posts.isNotEmpty()) {
                        return PlaceFeedResult(Page(posts, "${page + 1}"), plName = detectedPl ?: plNameHint)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                noteError(e)
            }
        }
        val plName = plNameHint?.takeIf(String::isNotBlank) ?: "Pl_Core_MixedFeed__4"
        try {
            val root = api.raw(
                "${ApiClient.DESKTOP}/p/aj/v6/mblog/mbloglist",
                cookie,
                mapOf(
                    "ajwvr" to "6",
                    "domain" to "100101",
                    "id" to containerId,
                    "script_uri" to "/p/$containerId",
                    "pl_name" to plName,
                    "feed_type" to "0",
                    "feed_sort" to "filter=checkin,3",
                    "feed_filter" to "filter=checkin,3",
                    "page" to "$page",
                    "pre_page" to "$page",
                ),
                extraHeaders = mapOf("Referer" to "${ApiClient.DESKTOP}/p/$containerId"),
            ).json()
            val fragment = root.optString("data")
            if (fragment.isNotBlank()) {
                val mids = withContext(Dispatchers.Default) {
                    Jsoup.parseBodyFragment(fragment).select("[action-type=feed_list_item][mid], [mid]")
                        .map { it.attr("mid").trim() }
                        .filter(placeMidPattern::matches)
                        .distinct()
                        .take(20)
                }
                val posts = hydratePlaceMids(cookie, mids)
                val result = PlaceFeedResult(Page(posts, if (posts.isEmpty()) "0" else "${page + 1}"), plName = plName)
                if (posts.isNotEmpty()) return result else record(result)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            noteError(e)
        }
    }
    // 2. Mobile PWA container API (100101 & 2306570042 + tabsInfo follow)
    suspend fun tryContainer(currentCid: String, fetch: suspend (String) -> JSONObject?): PlaceFeedResult? {
        return try {
            val root = fetch(currentCid) ?: return null
            val info = placeInfoFrom(root, id)
            val rows = placeStatuses(root)
            if (rows.isNotEmpty()) {
                val posts = parsePosts(cookie, rows).distinctBy(Post::id)
                return PlaceFeedResult(Page(posts, if (posts.isEmpty()) "0" else "${page + 1}"), info)
            }
            for (tabCid in placeFeedTabContainers(root, currentCid)) {
                val tabRoot = try { fetch(tabCid) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } ?: continue
                val tabRows = placeStatuses(tabRoot)
                if (tabRows.isNotEmpty()) {
                    val posts = parsePosts(cookie, tabRows).distinctBy(Post::id)
                    val tabInfo = placeInfoFrom(tabRoot, id) ?: info
                    return PlaceFeedResult(Page(posts, if (posts.isEmpty()) "0" else "${page + 1}"), tabInfo)
                }
            }
            PlaceFeedResult(Page(emptyList(), "0"), info)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            noteError(e)
            null
        }
    }
    for (cid in containers) {
        tryContainer(cid) { target -> placeContainerJson(cookie, target, page) }?.let {
            if (it.page.items.isNotEmpty()) return it else record(it)
        }
    }
    // 3. Native API fallback (optional; never trips global readRetryAt)
    for (cid in containers) {
        tryContainer(cid) { target -> nativeGet("cardlist", mapOf("containerid" to target, "page" to "$page")) }?.let {
            if (it.page.items.isNotEmpty()) return it else record(it)
        }
    }
    tryContainer(id) { poi -> nativeGet("place/poi_timeline", mapOf("poiid" to poi, "page" to "$page", "count" to "20")) }?.let {
        if (it.page.items.isNotEmpty()) return it else record(it)
    }
    fallback?.let { return it }
    val suffix = lastDetail?.let { "（$it）" }.orEmpty()
    throw IOException("暂无法通过接口读取该地点的帖子列表$suffix，可点上方按钮在网页中查看")
}

@Composable
internal fun PlaceLinkScreen(id: String, titleHint: String, gallery: (List<Media>, Int) -> Unit) {
    val model = LocalReview.current
    val context = LocalContext.current
    val cookie = model.sessionCookie
    val hint = remember(id, titleHint) { cleanPlaceHint(titleHint).ifBlank { cachedPlaceTitle(id) } }
    var place by remember(id, model.uid) { mutableStateOf<JSONObject?>(null) }
    var feedInfo by remember(id, model.uid) { mutableStateOf<JSONObject?>(null) }
    var feedPlName by remember(id, model.uid) { mutableStateOf<String?>(null) }
    LaunchedEffect(id, model.uid, cookie, model.restoringWebSession, hint) {
        if (model.restoringWebSession || model.demo) return@LaunchedEffect
        try {
            val region = placeRegionName(context, id)
            place = model.repository.linkedPlace(cookie, id, listOf(region, hint))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }
    val detail = place ?: feedInfo
    val title = detail?.optString("title").orEmpty().ifBlank { hint }.ifBlank { cachedPlaceTitle(id) }.ifBlank { "地理位置" }
    val address = detail?.optString("address").orEmpty().ifBlank {
        place?.let(::placeSubtitle).orEmpty()
    }.takeUnless { it == title }.orEmpty()
    val checkins = detail?.optLong("checkin_user_num")?.takeIf { it > 0 }
        ?: feedInfo?.optLong("checkin_user_num")?.takeIf { it > 0 }
    val searchableTitle = detail?.optString("title").orEmpty().ifBlank { hint }.ifBlank { cachedPlaceTitle(id) }
    val openWeb = { model.navigate("browser:${android.net.Uri.encode(placeWebUrl(id, model.repository.mobileOnly))}") }
    PagedContent(
        identity = "place:$id:${model.uid}:${model.demo}:${cookie.isNotBlank()}",
        load = { cursor ->
            if (model.demo) Page(emptyList())
            else {
                val page = cursor.toInt().coerceAtLeast(1)
                val result = model.repository.placePosts(cookie, id, page, feedPlName)
                result.plName?.let { feedPlName = it }
                result.info?.let { info ->
                    if (feedInfo == null || feedInfo?.optString("address").isNullOrBlank()) feedInfo = info
                }
                result.page
            }
        },
        itemKey = Post::id,
        largeFeed = true,
        contentPadding = PaddingValues(top = LocalContentTop.current, bottom = 24.dp),
        header = {
            item(key = "place-header") {
                ElevatedCard(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Outlined.Place, null, tint = MaterialTheme.colorScheme.primary)
                            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = reviewWeight(FontWeight.Bold))
                        }
                        if (address.isNotBlank()) Text(address, fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        checkins?.let { Text("$it 人签到", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                onClick = hapticClick(openWeb),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                modifier = Modifier.height(34.dp),
                            ) { Text("在网页中查看", fontSize = 13.sp) }
                            if (searchableTitle.isNotBlank()) {
                                OutlinedButton(
                                    onClick = hapticClick { model.openSearchResults(searchableTitle) },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    modifier = Modifier.height(34.dp),
                                ) { Text("搜索相关微博", fontSize = 13.sp) }
                            }
                        }
                    }
                }
            }
        },
        empty = {
            Column(
                Modifier.fillMaxWidth().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Outlined.Place, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.outlineVariant)
                Text("该地点暂无公开微博", color = MaterialTheme.colorScheme.onSurfaceVariant)
                FilledTonalButton(onClick = hapticClick(openWeb)) { Text("在网页中查看") }
            }
        },
    ) { PostRow(it, gallery) }
}
