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

internal data class PlaceBigPipeData(
    val mids: List<String>,
    val plName: String?,
    val lazyParams: Map<String, String>,
    val domIds: List<String>,
)

private fun extractBalancedJsonObject(source: String, openBrace: Int): Pair<String, Int>? {
    if (openBrace < 0 || openBrace >= source.length || source[openBrace] != '{') return null
    var depth = 0
    var inString = false
    var escaped = false
    for (i in openBrace until source.length) {
        val ch = source[i]
        if (inString) {
            if (escaped) escaped = false
            else if (ch == '\\') escaped = true
            else if (ch == '"') inString = false
        } else {
            when (ch) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(openBrace, i + 1) to (i + 1)
                }
            }
        }
    }
    return null
}

private fun parseQueryPairs(raw: String): Map<String, String> {
    if (raw.isBlank()) return emptyMap()
    val result = linkedMapOf<String, String>()
    raw.replace("&amp;", "&").split('&').forEach { part ->
        val key = part.substringBefore('=', "").trim()
        val value = part.substringAfter('=', "").trim()
        if (key.isNotBlank() && value.isNotBlank()) {
            result[key] = runCatching { java.net.URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
        }
    }
    return result
}

internal fun parsePlaceBigPipe(html: String): PlaceBigPipeData {
    val doc = Jsoup.parse(html)
    val mids = mutableListOf<String>()
    val domIds = mutableListOf<String>()
    val lazyParams = linkedMapOf<String, String>()
    var detectedPl: String? = null
    fun inspectFragment(fragment: String) {
        val parsed = Jsoup.parseBodyFragment(fragment)
        parsed.select("[action-type=feed_list_item][mid], [mid], [mrid]").forEach { el ->
            val mid = el.attr("mid").ifBlank { el.attr("mrid") }.trim()
            if (placeMidPattern.matches(mid)) mids += mid
        }
        parsed.select("[node-type=lazyload][action-data], [action-type=feed_list_page_morelist][action-data], [action-data]").forEach { el ->
            val data = el.attr("action-data")
            if (data.contains("feed_type=") || data.contains("pl_name=") || data.contains("domain_op=") || data.contains("page_id=") || data.contains("current_page=")) {
                parseQueryPairs(data).forEach { (k, v) -> lazyParams.putIfAbsent(k, v) }
            }
        }
    }
    for (script in doc.select("script")) {
        val body = script.data()
        var cursor = 0
        while (true) {
            val start = body.indexOf("FM.view(", cursor)
            if (start < 0) break
            val braceStart = body.indexOf('{', start + 8)
            if (braceStart < 0) break
            val extracted = extractBalancedJsonObject(body, braceStart)
            if (extracted == null) {
                cursor = braceStart + 1
                continue
            }
            val (rawJson, nextCursor) = extracted
            cursor = nextCursor
            val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: continue
            val domId = obj.optString("domid").trim()
            if (domId.isNotBlank()) {
                domIds += domId
                if (domId.contains("MixedFeed", ignoreCase = true)) {
                    if (detectedPl == null || !detectedPl.contains("MixedFeed", ignoreCase = true)) detectedPl = domId
                } else if (detectedPl == null && domId.contains("Feed", ignoreCase = true)) {
                    detectedPl = domId
                }
            }
            val fragment = obj.optString("html")
            if (fragment.isBlank()) continue
            if (domId.contains("Feed", ignoreCase = true) || fragment.contains("feed_list_item") || fragment.contains("lazyload") || fragment.contains("mbloglist")) {
                inspectFragment(fragment)
            }
        }
    }
    if (mids.isEmpty()) {
        doc.select("[action-type=feed_list_item][mid], [mid], [mrid]").forEach { el ->
            val mid = el.attr("mid").ifBlank { el.attr("mrid") }.trim()
            if (placeMidPattern.matches(mid)) mids += mid
        }
    }
    if (mids.isEmpty()) {
        Regex("""mid=\\?"([0-9]{12,22})\\?"""").findAll(html).forEach { match ->
            mids += match.groupValues[1]
        }
    }
    Regex("""/p/aj/v6/mblog/mbloglist\?([^"'\\<\s]+)""").findAll(html).forEach { match ->
        parseQueryPairs(match.groupValues[1]).forEach { (k, v) -> lazyParams.putIfAbsent(k, v) }
    }
    if (detectedPl == null) {
        detectedPl = lazyParams["pl_name"]?.takeIf(String::isNotBlank)
    }
    return PlaceBigPipeData(mids.distinct().take(20), detectedPl, lazyParams, domIds.distinct())
}

internal fun extractPlaceBigPipe(html: String): Pair<List<String>, String?> {
    val parsed = parsePlaceBigPipe(html)
    return parsed.mids to parsed.plName
}

private fun redirectSummary(baseUrl: String, location: String?): String {
    if (location.isNullOrBlank()) return ""
    return runCatching {
        val target = java.net.URI(baseUrl).resolve(location)
        val path = target.path.orEmpty().take(32)
        "${target.host.orEmpty()}$path"
    }.getOrDefault("")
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
    val found = mutableListOf<String>()
    val tabs = data.optJSONObject("tabsInfo")?.optJSONArray("tabs")
    tabs.objects().forEach { tab ->
        val cid = tab.optString("containerid").trim()
        if (cid.isNotBlank() && cid != currentContainer) found += cid
    }
    fun scanCards(items: List<JSONObject>, depth: Int = 0) {
        if (depth >= 4) return
        for (card in items) {
            val scheme = card.optString("scheme")
            if (scheme.contains("containerid=")) {
                val rawCid = Regex("""containerid=([^&#]+)""").find(scheme)?.groupValues?.get(1).orEmpty()
                val cid = runCatching { java.net.URLDecoder.decode(rawCid, "UTF-8") }.getOrDefault(rawCid).trim()
                if (cid.isNotBlank() && cid != currentContainer &&
                    (cid.startsWith("100101") || cid.startsWith("230657") || cid.contains("feed", ignoreCase = true) || cid.contains("checkin", ignoreCase = true))
                ) {
                    found += cid
                }
            }
            scanCards(card.optJSONArray("card_group").objects(), depth + 1)
        }
    }
    scanCards(data.optJSONArray("cards").objects())
    return found.distinct().take(4)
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
    auxCookie: String = "",
): PlaceFeedResult {
    require(id.matches(Regex("[A-Za-z0-9]{8,48}"))) { "地点标识无效" }
    val containerId = "100101$id"
    val containers = listOf(containerId, "2306570042$id")
    var fallback: PlaceFeedResult? = null
    val diagnostics = mutableListOf<String>()
    val webCookie = auxCookie.ifBlank { cookie }
    val canUseDesktop = auxCookie.isNotBlank() || (!mobileOnly && cookie.isNotBlank())
    var hitSsoLogout = false
    fun record(result: PlaceFeedResult) {
        if (fallback == null || (fallback?.info == null && result.info != null)) fallback = result
    }
    fun formatError(e: Exception, baseUrl: String = ""): String = when (e) {
        is com.review.weiboauth.WeiboApi.ApiFailure -> {
            val code = e.responseCode?.takeIf { it.isNotBlank() && it != "none" }
            if (code != null) code else e.category
        }
        is ApiHttpFailure -> {
            val target = if (baseUrl.isNotBlank()) redirectSummary(baseUrl, e.redirect) else ""
            if (target.contains("sso/logout")) hitSsoLogout = true
            if (target.isNotBlank()) "HTTP ${e.status}→$target" else "HTTP ${e.status}"
        }
        else -> e.message?.trim()?.take(40)?.takeIf {
            it.isNotBlank() && !it.contains("会话失效") && !it.contains("重新登录")
        }.orEmpty()
    }
    fun noteError(source: String, e: Exception, baseUrl: String = "") {
        val detail = formatError(e, baseUrl)
        if (detail.isNotBlank()) diagnostics += "$source:$detail"
    }
    // 1. Desktop v6 BigPipe HTML & mbloglist — exact match for https://weibo.com/p/100101<id>
    if (canUseDesktop) {
        var detectedPl: String? = plNameHint?.takeIf(String::isNotBlank)
        var lazyParams: Map<String, String> = emptyMap()
        suspend fun fetchDesktopHtml(initialParams: Map<String, String>): String? {
            var targetUrl = "${ApiClient.DESKTOP}/p/$containerId"
            var params = initialParams
            for (hop in 0..2) {
                try {
                    return api.raw(targetUrl, webCookie, params, html = true).text
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ApiHttpFailure) {
                    val next = e.redirect?.let { runCatching { java.net.URI(targetUrl).resolve(it) }.getOrNull() }
                    val safeDesktop = next != null && next.scheme == "https" && next.host == "weibo.com" &&
                        next.path.orEmpty().startsWith("/p/")
                    if (e.status in 300..399 && safeDesktop && hop < 2) {
                        targetUrl = next.toString()
                        params = emptyMap()
                    } else {
                        noteError("桌面页", e, targetUrl)
                        return null
                    }
                } catch (e: Exception) {
                    noteError("桌面页", e, targetUrl)
                    return null
                }
            }
            return null
        }
        if (page == 1) {
            val html = fetchDesktopHtml(mapOf("feed_sort" to "filter=checkin,3", "feed_filter" to "filter=checkin,3"))
            if (html != null) {
                val parsed = withContext(Dispatchers.Default) { parsePlaceBigPipe(html) }
                if (parsed.plName != null) detectedPl = parsed.plName
                if (parsed.lazyParams.isNotEmpty()) lazyParams = parsed.lazyParams
                if (parsed.mids.isNotEmpty()) {
                    val posts = hydratePlaceMids(webCookie, parsed.mids).ifEmpty {
                        if (cookie.isNotBlank() && cookie != webCookie) hydratePlaceMids(cookie, parsed.mids) else emptyList()
                    }
                    if (posts.isNotEmpty()) {
                        return PlaceFeedResult(Page(posts, "${page + 1}"), plName = detectedPl)
                    } else {
                        diagnostics += "桌面页:mid=${parsed.mids.size}/水合0"
                    }
                } else {
                    val plSummary = (parsed.plName ?: parsed.domIds.firstOrNull { it.startsWith("Pl_") }).orEmpty()
                    diagnostics += "桌面页:mid=0(len=${html.length}${if (plSummary.isNotBlank()) ",$plSummary" else ""})"
                }
            }
        }
        val plName = detectedPl ?: "Pl_Core_MixedFeed__4"
        val mblogUrl = "${ApiClient.DESKTOP}/p/aj/v6/mblog/mbloglist"
        val baseMblog = linkedMapOf(
            "ajwvr" to "6",
            "domain" to (lazyParams["domain"] ?: "100101"),
            "domain_op" to (lazyParams["domain_op"] ?: lazyParams["domain"] ?: "100101"),
            "id" to (lazyParams["id"] ?: containerId),
            "script_uri" to (lazyParams["script_uri"] ?: "/p/$containerId"),
            "pl_name" to plName,
            "tab" to (lazyParams["tab"] ?: "home"),
            "page" to "$page",
            "pre_page" to "$page",
            "__rnd" to "${System.currentTimeMillis()}",
        )
        for (extraKey in listOf("page_id", "from", "mod", "feed_filter", "feed_sort")) {
            lazyParams[extraKey]?.takeIf(String::isNotBlank)?.let { baseMblog[extraKey] = it }
        }
        val variants = listOf(
            baseMblog + mapOf("feed_type" to (lazyParams["feed_type"] ?: "1"), "pagebar" to "0", "feed_sort" to "filter=checkin,3", "feed_filter" to "filter=checkin,3"),
            (baseMblog - "feed_sort" - "feed_filter") + mapOf("feed_type" to (lazyParams["feed_type"] ?: "1"), "pagebar" to "0"),
            (baseMblog - "feed_sort" - "feed_filter") + mapOf("feed_type" to "0"),
        ).distinct()
        var lastMblogDiag = ""
        for (queryParams in variants) {
            try {
                val root = api.raw(
                    mblogUrl,
                    webCookie,
                    queryParams,
                    extraHeaders = mapOf("Referer" to "${ApiClient.DESKTOP}/p/$containerId"),
                ).json()
                val fragment = root.optString("data")
                if (fragment.isNotBlank()) {
                    val mids = withContext(Dispatchers.Default) {
                        Jsoup.parseBodyFragment(fragment).select("[action-type=feed_list_item][mid], [mid], [mrid]")
                            .map { it.attr("mid").ifBlank { it.attr("mrid") }.trim() }
                            .filter(placeMidPattern::matches)
                            .distinct()
                            .take(20)
                    }
                    val posts = hydratePlaceMids(webCookie, mids).ifEmpty {
                        if (cookie.isNotBlank() && cookie != webCookie) hydratePlaceMids(cookie, mids) else emptyList()
                    }
                    if (posts.isNotEmpty()) return PlaceFeedResult(Page(posts, "${page + 1}"), plName = plName)
                    lastMblogDiag = "列表:mid=${mids.size}/水合0"
                } else {
                    val code = root.optString("code").ifBlank { "空" }
                    val msg = root.optString("msg").trim().take(24)
                    lastMblogDiag = "列表:code=$code${if (msg.isNotBlank()) "($msg)" else ""}"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                noteError("列表", e, mblogUrl)
                if (hitSsoLogout) break
            }
        }
        if (lastMblogDiag.isNotBlank()) diagnostics += lastMblogDiag
        if (page == 1 && !hitSsoLogout) {
            val plainHtml = fetchDesktopHtml(emptyMap())
            if (plainHtml != null) {
                val parsed = withContext(Dispatchers.Default) { parsePlaceBigPipe(plainHtml) }
                if (parsed.mids.isNotEmpty()) {
                    val posts = hydratePlaceMids(webCookie, parsed.mids).ifEmpty {
                        if (cookie.isNotBlank() && cookie != webCookie) hydratePlaceMids(cookie, parsed.mids) else emptyList()
                    }
                    if (posts.isNotEmpty()) return PlaceFeedResult(Page(posts, "${page + 1}"), plName = parsed.plName ?: plName)
                }
            }
        }
    } else {
        diagnostics += if (cookie.isBlank()) "桌面:无Cookie" else "桌面:仅移动"
    }
    // 2. Mobile PWA container API (100101 & 2306570042 + tabsInfo follow)
    suspend fun tryContainer(source: String, currentCid: String, fetch: suspend (String) -> JSONObject?): PlaceFeedResult? {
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
            noteError(source, e)
            null
        }
    }
    for (cid in containers) {
        tryContainer("移动", cid) { target -> placeContainerJson(webCookie, target, page) }?.let {
            if (it.page.items.isNotEmpty()) return it else record(it)
        }
    }
    // 3. Native API fallback (optional; never trips global readRetryAt)
    for (cid in containers) {
        tryContainer("原生", cid) { target -> nativeGet("cardlist", mapOf("containerid" to target, "page" to "$page")) }?.let {
            if (it.page.items.isNotEmpty()) return it else record(it)
        }
    }
    tryContainer("原生", id) { poi -> nativeGet("place/poi_timeline", mapOf("poiid" to poi, "page" to "$page", "count" to "20")) }?.let {
        if (it.page.items.isNotEmpty()) return it else record(it)
    }
    fallback?.let { return it }
    if (hitSsoLogout) {
        throw IOException(
            if (auxCookie.isBlank())
                "当前登录不含完整网页会话，无法直读地点签到流。可在「设置 → 账号设置 → 辅助网页 Cookie」中补充（与原生登录共存）"
            else
                "辅助网页 Cookie 已失效，请在「设置 → 账号设置 → 辅助网页 Cookie」中更新"
        )
    }
    val summary = diagnostics.distinct().take(4).joinToString(" | ")
    val suffix = if (summary.isNotBlank()) "（$summary）" else ""
    throw IOException("暂无法读取该地点的帖子列表$suffix")
}

@Composable
internal fun PlaceLinkScreen(id: String, titleHint: String, gallery: (List<Media>, Int) -> Unit) {
    val model = LocalReview.current
    val context = LocalContext.current
    val cookie = model.sessionCookie
    val auxCookie = model.auxWebCookie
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
    PagedContent(
        identity = "place:$id:${model.uid}:${model.demo}:${cookie.isNotBlank()}:${auxCookie.hashCode()}",
        load = { cursor ->
            if (model.demo) Page(emptyList())
            else {
                val page = cursor.toInt().coerceAtLeast(1)
                val result = model.repository.placePosts(cookie, id, page, feedPlName, auxCookie = auxCookie)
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
                        if (searchableTitle.isNotBlank()) {
                            OutlinedButton(
                                onClick = hapticClick { model.openSearchResults(searchableTitle) },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.height(34.dp),
                            ) { Text("搜索相关微博", fontSize = 12.5.sp) }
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
            }
        },
    ) { PostRow(it, gallery) }
}
