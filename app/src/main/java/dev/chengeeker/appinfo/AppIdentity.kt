package dev.chengeeker.appinfo

import android.content.Context
import com.review.compose.BuildConfig

internal const val appName = "Review"
internal val appVersion: String = BuildConfig.VERSION_NAME
internal val buildNumber: Long = BuildConfig.VERSION_CODE.toLong()
internal val releaseFeed = ReleaseFeed("Review")

internal fun Context.privacyText(): String = assets.open("app_info/privacy.txt")
    .bufferedReader().use { it.readText().replace("\r\n", "\n").trim() }
