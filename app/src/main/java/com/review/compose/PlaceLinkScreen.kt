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

private suspend fun placeRegionName(context: Context, id: String): String {
    val code = placeRegionCode(id) ?: return ""
    return withContext(Dispatchers.IO) {
        context.assets.open("place_regions.tsv").bufferedReader().useLines { rows ->
            rows.firstOrNull { it.startsWith("$code\t") }?.substringAfter('\t').orEmpty()
        }
    }
}

private fun cleanPlaceHint(raw: String): String = raw.trim().removePrefix("📍").trim().takeIf {
    it.length in 2..80 && it !in setOf("网页链接", "微博", "地点", "地理位置") && !it.contains("://")
}.orEmpty()

internal data class PlaceFeedResult(val page: Page<Post>, val info: JSONObject? = null)

private fun placeInfoFrom(root: JSONObject, id: String): JSONObject? {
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
    return JSONObject().put("poiid", id).put("title", title).apply {
        if (address.isNotBlank() && address != title) put("address", address)
        val checkins = info.optLong("checkin_user_num").takeIf { it > 0 }
            ?: info.optLong("checkin_num").takeIf { it > 0 }
        if (checkins != null) put("checkin_user_num", checkins)
    }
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

internal suspend fun Repository.linkedPlace(cookie: String, id: String, queries: List<String>): JSONObject {
    require(id.matches(Regex("[A-Za-z0-9]{8,48}"))) { "地点标识无效" }
    fun matching(items: List<JSONObject>) = items.map(::normalizePlace)
        .firstOrNull { it.optString("poiid").equals(id, true) && it.optString("title").isNotBlank() }
    if (cookie.isNotBlank() && !mobileOnly) {
        for (query in queries.filter(String::isNotBlank).distinct()) {
            matching(picker(cookie, "place", query))?.let { return it }
        }
    }
    val native = nativeGet("place/pois/show", mapOf("poiid" to id))
    matching(listOfNotNull(native?.optJSONObject("data") ?: native))?.let { return it }
    throw IOException("服务暂未返回这个地点的资料")
}

internal suspend fun Repository.placePosts(cookie: String, id: String, page: Int): PlaceFeedResult {
    require(id.matches(Regex("[A-Za-z0-9]{8,48}"))) { "地点标识无效" }
    val containerId = "100101$id"
    var fallback: PlaceFeedResult? = null
    var lastError: Exception? = null
    fun record(result: PlaceFeedResult) {
        if (fallback == null || (fallback?.info == null && result.info != null)) fallback = result
    }
    suspend fun tryContainer(fetch: suspend () -> JSONObject?): PlaceFeedResult? {
        return try {
            val root = fetch() ?: return null
            val info = placeInfoFrom(root, id)
            val rows = placeStatuses(root)
            val posts = if (rows.isEmpty()) emptyList() else parsePosts(cookie, rows).distinctBy(Post::id)
            val next = if (posts.isEmpty()) "0" else "${page + 1}"
            PlaceFeedResult(Page(posts, next), info)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError = e
            null
        }
    }
    tryContainer { nativeGet("cardlist", mapOf("containerid" to containerId, "page" to "$page")) }?.let {
        if (it.page.items.isNotEmpty()) return it else record(it)
    }
    tryContainer { nativeGet("place/poi_timeline", mapOf("poiid" to id, "page" to "$page", "count" to "20")) }?.let {
        if (it.page.items.isNotEmpty()) return it else record(it)
    }
    tryContainer {
        api.get(ApiClient.MOBILE + "/api/container/getIndex", api.cookieFor(ApiClient.MOBILE, cookie),
            mapOf("containerid" to containerId, "page" to "$page"))
    }?.let {
        if (it.page.items.isNotEmpty()) return it else record(it)
    }
    if (!mobileOnly && cookie.isNotBlank()) {
        try {
            val root = api.get(ApiClient.DESKTOP + "/p/aj/v6/mblog/mbloglist", cookie, mapOf(
                "domain" to "100101",
                "id" to containerId,
                "page" to "$page",
                "pre_page" to "$page",
                "feed_type" to "0",
                "script_uri" to "/p/$containerId",
                "pl_name" to "Pl_Core_MixedFeed__5",
            ))
            val html = root.optString("data")
            if (html.isNotBlank()) {
                val ids = withContext(Dispatchers.Default) {
                    Jsoup.parse(html).select("[mid]")
                        .map { it.attr("mid") }
                        .filter { it.matches(Regex("[0-9]+")) }
                        .distinct()
                        .take(20)
                }
                val rows = mutableListOf<JSONObject>()
                for (batch in ids.chunked(4)) {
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
                val posts = if (rows.isEmpty()) emptyList() else parsePosts(cookie, rows).distinctBy(Post::id)
                val result = PlaceFeedResult(Page(posts, if (posts.isEmpty()) "0" else "${page + 1}"), placeInfoFrom(root, id))
                if (posts.isNotEmpty()) return result else record(result)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError = e
        }
    }
    return fallback ?: throw (lastError ?: IOException("暂时无法加载该地点的微博"))
}

@Composable
internal fun PlaceLinkScreen(id: String, titleHint: String, gallery: (List<Media>, Int) -> Unit) {
    val model = LocalReview.current
    val context = LocalContext.current
    val cookie = model.sessionCookie
    val hint = remember(titleHint) { cleanPlaceHint(titleHint) }
    var place by remember(id, model.uid) { mutableStateOf<JSONObject?>(null) }
    var feedInfo by remember(id, model.uid) { mutableStateOf<JSONObject?>(null) }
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
    val title = detail?.optString("title").orEmpty().ifBlank { hint }.ifBlank { "地理位置" }
    val address = detail?.optString("address").orEmpty().ifBlank {
        place?.let(::placeSubtitle).orEmpty()
    }.takeUnless { it == title }.orEmpty()
    val checkins = detail?.optLong("checkin_user_num")?.takeIf { it > 0 }
        ?: feedInfo?.optLong("checkin_user_num")?.takeIf { it > 0 }
    val searchableTitle = detail?.optString("title").orEmpty().ifBlank { hint }
    PagedContent(
        identity = "place:$id:${model.uid}:${model.demo}:${cookie.isNotBlank()}",
        load = { cursor ->
            if (model.demo) Page(emptyList())
            else {
                val page = cursor.toInt().coerceAtLeast(1)
                val result = model.repository.placePosts(cookie, id, page)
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
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(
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
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.Place, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.outlineVariant)
                Text("该地点暂无公开微博", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    ) { PostRow(it, gallery) }
}
