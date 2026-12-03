package com.fengkao.timetable.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * 应用内更新：下载 APK → 校验 → 拉起系统安装器。
 *
 * 为什么自己下载而不是丢给浏览器：浏览器下完会落到「下载」目录，用户还得去文件管理器里
 * 找那个 apk 点开，多两步就有人放弃了。自己下载 + FileProvider 直接跳安装器，是一步。
 *
 * 三个必须满足的前提，缺一个都装不上：
 * 1. `REQUEST_INSTALL_PACKAGES` 权限（Android 8.0 起是普通权限，但要用户在设置里允许本应用安装）
 * 2. `FileProvider` 把 `file://` 换成 `content://`（Android 7.0 起禁止跨应用传 file://）
 * 3. 新包签名必须和已装的完全一致，否则系统拒绝覆盖——这就是 `timetable-release.jks`
 *    丢了以后所有人只能卸载重装的原因。
 */
object ApkInstaller {

    /** 与 AndroidManifest 里 provider 的 authorities 保持一致。 */
    private fun authority(context: Context) = "${context.packageName}.updates"

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /** 是否已经允许本应用安装未知来源应用。 */
    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()

    /** 没权限时把用户送到「安装未知应用」开关页，别只说一句「请去设置里开」。 */
    fun openInstallPermission(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    /**
     * 下载 APK 到应用私有缓存。失败会抛异常，由调用方转成界面提示。
     *
     * @param onProgress 已下载字节数 / 总字节数（总数未知时为 0）
     */
    suspend fun download(
        context: Context,
        info: UpdateInfo,
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> },
    ): File = withContext(Dispatchers.IO) {
        val url = info.apkUrl ?: throw IOException("版本清单里没有 APK 下载地址")
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        // 先清掉旧包：缓存目录攒几个 13 MB 的 apk 很快就占空间了
        dir.listFiles()?.forEach { it.delete() }
        val target = File(dir, "puyuan-${info.version}.apk")

        val request = Request.Builder().url(url).header("User-Agent", "puyuan-android").build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("下载失败：服务器返回 ${response.code}")
            val body = response.body ?: throw IOException("下载失败：响应为空")
            val total = body.contentLength().takeIf { it > 0 } ?: info.sizeBytes
            body.byteStream().use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var downloaded = 0L
                    var lastReport = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        // 每 256 KB 刷一次进度，避免回调过密把主线程压住
                        if (downloaded - lastReport >= 256 * 1024) {
                            onProgress(downloaded, total)
                            lastReport = downloaded
                        }
                    }
                    onProgress(downloaded, total)
                }
            }
        }

        if (target.length() == 0L) throw IOException("下载失败：文件为空")
        // 清单给了哈希就必须对上。下载被截断、被运营商劫持插广告都会在这里暴露，
        // 而不是等用户点安装时报「解析包时出现问题」。
        info.sha256?.let { expected ->
            val actual = sha256(target)
            if (!actual.equals(expected, ignoreCase = true)) {
                target.delete()
                throw IOException("安装包校验失败，请重新下载")
            }
        }
        target
    }

    /**
     * 拉起系统安装器。返回 false 表示缺「安装未知应用」权限，调用方应引导用户去开启。
     */
    fun install(context: Context, apk: File): Boolean {
        if (!apk.exists()) return false
        if (!canInstall(context)) {
            openInstallPermission(context)
            return false
        }
        val uri = FileProvider.getUriForFile(context, authority(context), apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
