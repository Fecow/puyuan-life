package com.fengkao.timetable.ui.update

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fengkao.timetable.BuildConfig
import com.fengkao.timetable.data.update.UpdateInfo
import com.fengkao.timetable.ui.theme.BrandGreen
import com.fengkao.timetable.ui.theme.BrandGreenSoft
import com.fengkao.timetable.ui.theme.CardWhite
import com.fengkao.timetable.ui.theme.InkDark
import com.fengkao.timetable.ui.theme.InkGray
import com.fengkao.timetable.ui.theme.InkMid

/**
 * 发现新版本时的弹窗。
 *
 * 有 APK 直链时主按钮是「下载并安装」——下载、校验、拉起系统安装器一条龙；
 * 只有发布页（没挂 APK）时才退回「打开发布页」交给浏览器。
 * 「不再提示」记的是具体版本号，所以下个版本放出来仍会提醒，不会一关就永久静音；
 * 但清单里标了强制更新（`force`）时不给这个出口。
 */
@Composable
fun UpdateDialog(
    info: UpdateInfo,
    onInstall: () -> Unit,
    onLater: () -> Unit,
    onSkipVersion: () -> Unit,
    downloading: Boolean = false,
    progress: Int = 0,
    error: String? = null,
) {
    AlertDialog(
        onDismissRequest = { if (!downloading) onLater() },
        containerColor = CardWhite,
        shape = RoundedCornerShape(20.dp),
        title = {
            Column {
                Text("发现新版本 ${info.version}", color = InkDark, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    "当前版本 ${BuildConfig.VERSION_NAME}" +
                        if (info.sizeBytes > 0) " · ${formatSize(info.sizeBytes)}" else "",
                    color = InkGray,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        },
        text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                if (info.notes.isNotBlank()) {
                    // Release 正文是 Markdown 原文，这里按纯文本展示：# 和小节标题原样保留，
                    // 比硬塞一个 Markdown 渲染器稳，字数也不多。
                    Text(cleanNotes(info.notes), color = InkMid, fontSize = 13.sp, lineHeight = 20.sp)
                } else {
                    Text("这个版本带来了一些改进与修复。", color = InkMid, fontSize = 13.sp)
                }

                if (downloading) {
                    Spacer(Modifier.padding(top = 10.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(BrandGreenSoft),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(progress.coerceIn(0, 100) / 100f)
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(BrandGreen),
                        )
                    }
                    Text(
                        if (progress > 0) "正在下载 $progress%" else "正在连接…",
                        color = InkGray,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }

                error?.let {
                    Spacer(Modifier.padding(top = 10.dp))
                    Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp, lineHeight = 18.sp)
                }

                if (info.force) {
                    Spacer(Modifier.padding(top = 10.dp))
                    Text("这个版本已停止支持，更新后才能继续正常使用。", color = InkMid, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onInstall, enabled = !downloading) {
                Text(
                    when {
                        downloading -> "下载中 $progress%"
                        info.apkUrl != null -> "下载并安装"
                        // 说明里带了网盘链接时，按钮如实写出去哪下，别让人以为是应用内下载
                        info.pageUrl.contains("quark") || info.pageUrl.contains("alipan") -> "去网盘下载"
                        else -> "打开发布页"
                    },
                    color = if (downloading) InkGray else BrandGreen,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onLater, enabled = !downloading) {
                    Text("以后再说", color = InkGray, fontSize = 13.sp)
                }
                if (!info.force) {
                    TextButton(onClick = onSkipVersion, enabled = !downloading) {
                        Text("不再提示", color = InkGray, fontSize = 13.sp)
                    }
                }
            }
        },
    )
}

/** 13561359 -> "12.9 MB"，只用于弹窗上的体量提示。 */
internal fun formatSize(bytes: Long): String = when {
    bytes >= 1024L * 1024 -> String.format("%.1f MB", bytes / 1024.0 / 1024.0)
    bytes >= 1024L -> String.format("%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

/**
 * 关于页里那行「检查更新 / 有新版本」入口。
 */
@Composable
fun UpdateRow(
    checking: Boolean,
    latest: UpdateInfo?,
    hint: String?,
    hintError: Boolean,
    onCheck: () -> Unit,
) {
    val context = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                when {
                    checking -> "正在检查更新…"
                    latest != null -> "发现新版本 ${latest.version}"
                    else -> "检查更新"
                },
                color = if (latest != null) BrandGreen else InkDark,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            val sub = when {
                latest != null -> "当前 ${BuildConfig.VERSION_NAME} · 点击查看更新内容"
                checking -> "正在连接更新服务器"
                hint != null -> hint
                else -> "当前版本 ${BuildConfig.VERSION_NAME}"
            }
            Text(
                sub,
                color = if (hintError) InkMid else InkGray,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        Spacer(Modifier.padding(horizontal = 4.dp))
        TextButton(onClick = onCheck, enabled = !checking) {
            Text(
                if (latest != null) "更新" else "检查",
                color = if (checking) InkGray else BrandGreen,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (checking) BrandGreenSoft.copy(alpha = 0.4f) else BrandGreenSoft)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

/** 兜底出口：没有 APK 直链时打开发布页，交给浏览器处理。 */
fun openUpdatePage(context: android.content.Context, info: UpdateInfo) {
    val url = info.apkUrl ?: info.pageUrl
    if (url.isBlank()) return
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/**
 * Release 正文是 Markdown 原文，这里只剥离标记符号、保留文字：
 * 标题的 `#`、列表的 `- `、行内 `**粗体**`、`` `代码` ``、`[文字](链接)` 都还原成纯文本，
 * 上下文里塞一个 Markdown 渲染器不值得，字数也不多。
 */
private val mdLink = Regex("""\[([^\]]*)]\(([^)]*)\)""")

internal fun cleanNotes(raw: String): String = raw.lineSequence()
    .map { line ->
        line
            // 列表符号必须先转成「·」，否则下一步会把 `*` 当强调符号吃掉
            .replace(Regex("""^\s*[-*+]\s+"""), "· ")
            .replace(Regex("""^\s*#{1,6}\s*"""), "")
            .let { mdLink.replace(it, "$1") }
            .replace(Regex("""(\*\*|__|\*|`|~~)"""), "")
            .trim()
    }
    .filter { it.isNotBlank() }
    .joinToString("\n")
