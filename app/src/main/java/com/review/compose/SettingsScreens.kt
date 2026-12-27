package com.review.compose

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CopyAll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun PreferencesGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp), style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    SettingsCard(content)
    Spacer(Modifier.height(32.dp))
}
@Composable
fun Preference(title: String, icon: ImageVector? = null, subtitle: String = "", onClick: () -> Unit) {
    SettingsTile(headlineContent = { Text(title, fontSize = 15.sp, lineHeight = 20.25.sp) }, supportingContent = if (subtitle.isBlank()) null else {{ Text(subtitle, fontSize = 12.5.sp, lineHeight = 17.5.sp) }},
        leadingContent = icon?.let { { Icon(it, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) } },
        trailingContent = { Icon(Icons.Outlined.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        modifier = Modifier.reviewClickable(onClick = onClick))
}
@Composable
fun SettingsScreen(model: ReviewModel) {
    val info = dev.chengeeker.appinfo.rememberAppInfo(reviewPulse())
    val selection = LocalListSelection.current
    fun open(name: String) {
        if (selection?.name == name) return
        if (selection != null) model.backFrom(selection)
        model.navigate(name)
    }
    var dialog by remember { mutableStateOf("") }
    val top = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = top + 20.dp, bottom = rootScrollBottom(model))) {
        PreferencesGroup("偏好与功能") {
            Preference("个性化", Icons.Outlined.Palette) { open("theme") }
            Preference("微博样式", Icons.Outlined.Style) { open("style") }
            Preference("订阅消息提醒", Icons.Outlined.NotificationsActive) { open("notifications") }
        }
        PreferencesGroup("存储与备份") {
            Preference("存储设置", Icons.Outlined.FolderOpen) { open("storage") }
            Preference("缓存管理", Icons.Outlined.CleaningServices) { open("cache") }
            Preference("WebDAV备份", Icons.Outlined.CloudSync) { open("backup") }
        }
        PreferencesGroup("账号设置") {
            if (model.uid.isBlank()) Preference("登录账号", Icons.Outlined.Login) { open("account") }
            else {
                Preference("检测账号凭据有效性", Icons.Outlined.VerifiedUser, "${model.me?.name ?: "已登录用户"} · UID ${model.uid}") {
                    model.mutate { model.checkAccount() }
                }
                Preference(
                    "辅助网页 Cookie",
                    Icons.Outlined.Language,
                    when {
                        !model.hasNativeLogin -> "当前已是网页登录 · 点此查看或新增原生登录"
                        model.auxWebCookie.isNotBlank() -> "已配置 · 仅用于地点等网页界面（可随时替换）"
                        else -> "可选 · 与原生登录共存，用于地点签到页等网页界面"
                    },
                ) { dialog = if (model.hasNativeLogin) "auxCookie" else "webLoginInfo" }
                if (model.sessionCookie.isBlank()) Preference("导入 Cookie", Icons.Outlined.Key) { open("account") }
                else Preference("导出账号凭据 / Cookie", Icons.Outlined.Key) { dialog = "export" }
                Preference("退出登录", Icons.Outlined.Logout) { dialog = "logout" }
            }
        }
        PreferencesGroup("关于与支持") {
            Preference("检查更新", Icons.Outlined.SystemUpdate, onClick = info.check)
            Preference("开放源代码许可", Icons.Outlined.Description, onClick = info.licenses)
            Preference("隐私政策", Icons.Outlined.PrivacyTip, onClick = info.privacy)
            Preference("关于应用", Icons.Outlined.Info, "版本 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）") { dialog = "about" }
        }
    }
    when (dialog) {
        "about" -> AboutDialog { dialog = "" }
        "export" -> AccountCredentialsSheet(model.me?.name.orEmpty(), model.uid, model.sessionCookie,
            onCopied = { model.notice = it }, onDismiss = { dialog = "" })
        "auxCookie" -> AuxWebCookieSheet(
            configured = model.auxWebCookie.isNotBlank(),
            busy = model.accountLoading,
            error = model.accountError,
            onSave = { value -> model.saveAuxWebCookie(value); dialog = "" },
            onWebLogin = { dialog = ""; model.navigate("webLogin:aux") },
            onClear = { model.clearAuxWebCookie(); dialog = "" },
            onDismiss = { dialog = "" },
        )
        "webLoginInfo" -> ReviewAlertDialog(
            onDismissRequest = { dialog = "" },
            title = { Text("当前已是网页登录") },
            text = { Text("你当前直接使用网页会话登录，无需额外配置辅助网页 Cookie。如需更稳定的长期登录状态，可新增原生登录——登录同一账号成功后，当前网页 Cookie 会自动转为辅助网页 Cookie 与原生登录共存。") },
            confirmButton = { TextButton(onClick = hapticClick { dialog = ""; model.startNativeLoginPreservingWebCookie() }) { Text("新增原生登录") } },
            dismissButton = { TextButton(onClick = hapticClick { dialog = "" }) { Text("知道了") } },
        )
        "logout" -> ReviewAlertDialog(onDismissRequest = { dialog = "" }, title = { Text("确认退出登录？") },
            text = { Text("退出登录后将彻底清理本地所有 Cookie、会话凭据及 WebView 状态。") },
            confirmButton = { TextButton(onClick = hapticClick { model.logout(); dialog = "" }) { Text("退出") } },
            dismissButton = { TextButton(onClick = hapticClick { dialog = "" }) { Text("取消") } })
    }
}

@Composable
private fun AuxWebCookieSheet(
    configured: Boolean,
    busy: Boolean,
    error: String?,
    onSave: (String) -> Unit,
    onWebLogin: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    var value by remember { mutableStateOf("") }
    ReviewAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("辅助网页 Cookie") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "与当前原生登录独立共存，不会覆盖主账号。过期后可随时替换或清除，仅用于地点签到页、内置网页等需要完整 weibo.com 网页会话的界面。",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it.take(32768) },
                    placeholder = { Text("粘贴完整 weibo.com Cookie（含 SUB、SUBP 等）", fontSize = 12.5.sp) },
                    minLines = 3,
                    maxLines = 5,
                    enabled = !busy,
                    textStyle = LocalTextStyle.current.copy(fontSize = 12.5.sp, fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.takeIf(String::isNotBlank)?.let {
                    Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = hapticClick(onWebLogin), enabled = !busy) { Text("网页登录获取", fontSize = 12.5.sp) }
                    if (configured) TextButton(onClick = hapticClick(onClear), enabled = !busy) { Text("清除", fontSize = 12.5.sp) }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = hapticClick { if (value.isNotBlank()) onSave(value) },
                enabled = value.isNotBlank() && !busy,
            ) { Text("验证并保存") }
        },
        dismissButton = { TextButton(onClick = hapticClick(onDismiss)) { Text("取消") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AccountCredentialsSheet(nickname: String, uid: String, cookie: String, onCopied: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val sub = remember(cookie) {
        cookie.splitToSequence(';').firstNotNullOfOrNull { entry ->
            if (entry.substringBefore('=').trim().equals("SUB", ignoreCase = true))
                entry.substringAfter('=', "").trim().takeIf { it.isNotEmpty() && it != "deleted" }
            else null
        }.orEmpty()
    }
    fun copy(value: String, label: String, notice: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value).apply {
            if (Build.VERSION.SDK_INT >= 33) description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        })
        onDismiss()
        onCopied(notice)
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 16.dp)) {
            Text("导出账号凭据 / Cookie", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("当前账号: ${nickname.ifBlank { "未命名" }} (UID: ${uid.ifBlank { "未知 UID" }})",
                fontSize = 13.sp, color = colors.primary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(14.dp))
            CredentialCopyBlock("SUB 核心令牌 (用于轻量鉴权)", sub, 60, "未检测到 SUB 凭据", "复制 SUB", Icons.Rounded.ContentCopy) {
                copy(sub, "SUB", "已复制 SUB 凭据到剪贴板")
            }
            Spacer(Modifier.height(12.dp))
            CredentialCopyBlock("完整 Cookie 字符串 (Full Session)", cookie, 80, "未检测到完整 Cookie", "复制全部", Icons.Rounded.CopyAll) {
                copy(cookie, "Cookie", "已复制完整 Cookie 字符串到剪贴板")
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun CredentialCopyBlock(title: String, value: String, previewLength: Int, empty: String, action: String, icon: ImageVector, onCopy: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = .5f), RoundedCornerShape(12.dp)).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            TextButton(onClick = hapticClick(onCopy), enabled = value.isNotBlank()) {
                Icon(icon, null, Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text(action)
            }
        }
        val preview = if (value.length > previewLength) value.take(previewLength) + "..." else value
        Text(preview.ifBlank { empty }, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
    }
}
@Composable
fun TogglePreference(title: String, key: String, default: Boolean = false, subtitle: String = "") {
    val model = LocalReview.current
    ReviewListItem(headlineContent = { Text(title) }, supportingContent = if (subtitle.isBlank()) null else {{ Text(subtitle) }},
        trailingContent = { Switch(model.bool(key, default), hapticChange { model.setOption(key, it) }) }, colors = ListItemDefaults.colors(containerColor = Color.Transparent))
}
