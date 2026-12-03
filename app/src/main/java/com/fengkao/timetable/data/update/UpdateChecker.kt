package com.fengkao.timetable.data.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 一个更新源返回的版本信息，两种来源（GitHub Release / 自建清单）统一成这一个结构。
 */
data class UpdateInfo(
    /** 版本名，如 1.0.1 */
    val version: String,
    /** 版本号，覆盖安装靠它比较。来源没给就是 0，此时退回按版本名比较。 */
    val versionCode: Int,
    /** 标题 */
    val title: String,
    /** 更新说明（纯文本，一行一条） */
    val notes: String,
    /** 打不开安装器时的兜底网页 */
    val pageUrl: String,
    /** APK 直链，为空时只能走浏览器 */
    val apkUrl: String?,
    /** APK 的 SHA-256，下载完要对上才允许安装；来源没给就不校验 */
    val sha256: String?,
    /** 期望的文件字节数，用于进度条；0 表示未知 */
    val sizeBytes: Long,
    /** 低于最低支持版本时强制更新 */
    val force: Boolean,
    /** 是否比当前安装的版本新 */
    val newer: Boolean,
    /**
     * GitHub Release 页面。和 [panUrl] 一起交给用户自己挑：
     * 国内直连 GitHub 的资产下不动，但有人手上有梯子；两条路都给，别替用户决定。
     */
    val githubUrl: String? = null,
    /** 网盘分享页（夸克 / 阿里云盘），国内速度正常，只能跳浏览器手动下载 */
    val panUrl: String? = null,
)

/**
 * 检查更新。支持两种源，配置哪个用哪个：
 *
 * 1. **GitHub Releases**（`puyuan.githubRepo=用户名/仓库名`）
 *    读 `/releases/latest`。免费、发版一步到位，缺点是国内直连 `api.github.com` 和
 *    `objects.githubusercontent.com` 经常超时，所以只建议在内测阶段用。
 * 2. **自建静态清单**（`puyuan.updateUrl=https://…/version.json`）
 *    一个 JSON + 一个 APK，放对象存储或静态站都行。国内速度快，正式分发建议用这个。
 *
 * 两个都留空时 `configured == false`，调用方应当静默跳过检查——
 * 原来这行代码指向的是上游项目 `f3ngka0/nishi` 的仓库，读到的是**别人的版本号**，
 * 会推出一个包名和签名都对不上的更新，只能卸载重装。现在宁可不检查，也不推错包。
 */
class UpdateChecker(
    private val manifestUrl: String = "",
    private val githubRepo: String = "",
    private val currentVersion: String,
    private val currentVersionCode: Int = 0,
    /**
     * 内置的网盘分享页。Release 说明里没写网盘链接时用它兜底，
     * 这样换不换说明都能给用户一条国内能走的路。
     */
    private val defaultPanUrl: String = "",
) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /** 是否配了更新源。没配时调用方应当静默跳过，而不是弹「检查失败」。 */
    val configured: Boolean get() = manifestUrl.isNotBlank() || githubRepo.isNotBlank()

    /** 当前实际使用的源，用于界面提示和排查。 */
    val sourceName: String
        get() = when {
            manifestUrl.isNotBlank() -> "自建清单"
            githubRepo.isNotBlank() -> "GitHub"
            else -> "未配置"
        }

    suspend fun check(): Result<UpdateInfo> = withContext(Dispatchers.IO) {
        runCatching {
            when {
                manifestUrl.isNotBlank() -> parseManifest(
                    fetch(manifestUrl), currentVersion, currentVersionCode, defaultPanUrl,
                )
                githubRepo.isNotBlank() -> parseGithubRelease(
                    fetch("https://api.github.com/repos/$githubRepo/releases/latest"),
                    currentVersion, currentVersionCode, defaultPanUrl,
                )
                else -> throw IOException("服务器地址未配置，当前版本不支持在线更新")
            }
        }
    }

    private fun fetch(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            // 绕过中间层缓存：发版后立刻能查到新版本，而不是拿到上一次的响应
            .header("Cache-Control", "no-cache")
            .header("User-Agent", "puyuan-android/$currentVersion")
            .build()
        return http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException(
                    when (response.code) {
                        403, 429 -> "请求太频繁，稍后再试"
                        404 -> "还没有发布过版本"
                        else -> "服务器返回 ${response.code}"
                    }
                )
            }
            response.body?.string().orEmpty()
        }
    }

    companion object {
        /** "v1.2.0" / "1.2.0-beta" -> "1.2.0" */
        fun normalizeVersion(raw: String): String =
            raw.trim().removePrefix("v").removePrefix("V")
                .takeWhile { it.isDigit() || it == '.' }
                .trimEnd('.')

        /**
         * 语义化比较：逐段比数字，缺的段按 0 算，所以 1.3 比 1.2.9 新。
         * 解析不出来时退回 false（宁可漏报，也不给用户推一个假更新）。
         */
        fun isNewer(candidate: String, current: String): Boolean {
            val a = candidate.split('.').map { it.toIntOrNull() ?: return false }
            val b = current.split('.').map { it.toIntOrNull() ?: return false }
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }

        /**
         * 解析自己发布的 `version.json`（`tools/release.sh` 生成）：
         *
         * ```json
         * {
         *   "versionCode": 10001, "versionName": "1.0.1",
         *   "minSupportedVersionCode": 10000,
         *   "apkUrl": "https://…/puyuan-1.0.1.apk",
         *   "sha256": "…", "size": 13561359,
         *   "notes": "修复…", "pageUrl": "https://…/"
         * }
         * ```
         */
        fun parseManifest(
            body: String,
            currentVersion: String,
            currentVersionCode: Int,
            defaultPanUrl: String = "",
        ): UpdateInfo {
            val json = JSONObject(body)
            val version = normalizeVersion(
                json.optString("versionName").ifBlank { json.optString("version") }
            )
            if (version.isBlank()) throw IOException("版本清单里没有版本号")
            val code = json.optInt("versionCode", 0)
            val minSupported = json.optInt("minSupportedVersionCode", 0)
            return UpdateInfo(
                version = version,
                versionCode = code,
                title = json.optString("title").ifBlank { "普院生活 $version" },
                notes = json.optString("notes").ifBlank { json.optString("changelog") }.trim(),
                pageUrl = json.optString("pageUrl"),
                apkUrl = json.optString("apkUrl").takeIf { it.isNotBlank() },
                sha256 = json.optString("sha256").takeIf { it.length == 64 },
                sizeBytes = json.optLong("size", 0L),
                force = json.optBoolean("force", false) ||
                    (minSupported > 0 && currentVersionCode in 1 until minSupported),
                newer = isNewerThan(code, version, currentVersionCode, currentVersion),
                githubUrl = json.optString("githubUrl").takeIf { it.isNotBlank() },
                panUrl = json.optString("panUrl").takeIf { it.isNotBlank() }
                    ?: defaultPanUrl.takeIf { it.isNotBlank() },
            )
        }

        /**
         * 解析 GitHub `releases/latest`。
         *
         * 用 `latest` 而不是列表接口——它本身就排除了 draft 和 prerelease，
         * 不会把测试版推给普通用户。
         *
         * 版本号优先取 tag（`v1.0.1` → `1.0.1`），取不到再退回 Release 标题。
         * SHA-256 取 `digest` 字段（GitHub 2025 年起为每个 asset 生成，
         * 形如 `sha256:abcd…`）；老发布没有这个字段，此时下载后不校验。
         */
        /**
         * Release 说明里出现的网盘分享链接。
         *
         * 用途：GitHub 的 Release 资产在国内下不动（数据面被阻断），但夸克、阿里云盘这类
         * 网盘国内速度正常。把分享链接写进 Release 说明，客户端就改走「打开网盘页手动下载」，
         * 而不是卡在 0% 的进度条上。
         *
         * 用说明正文传递而不是编译进包的原因：换一次网盘链接只需编辑 Release 说明，
         * 不用重新出包、不用让所有人再更新一次。
         */
        private val PAN_LINK = Regex(
            """https?://(?:pan\.quark\.cn/s/|www\.aliyundrive\.com/s/|www\.alipan\.com/s/)[A-Za-z0-9_-]+"""
        )

        fun parseGithubRelease(
            body: String,
            currentVersion: String,
            currentVersionCode: Int,
            defaultPanUrl: String = "",
        ): UpdateInfo {
            val json = JSONObject(body)
            val tag = json.optString("tag_name").ifBlank { json.optString("name") }
            val version = normalizeVersion(tag)
            if (version.isBlank()) throw IOException("版本号无法识别")
            val asset = pickApk(json.optJSONArray("assets"))
            val digest = asset?.optString("digest").orEmpty()
            val notes = json.optString("body").trim()
            // 说明里给了网盘链接就用它，并主动清掉 APK 直链——
            // 留着直链会让用户点「下载并安装」后卡住，比不给入口更糟。
            val panLink = PAN_LINK.find(notes)?.value ?: defaultPanUrl.takeIf { it.isNotBlank() }
            val htmlUrl = json.optString("html_url").takeIf { it.isNotBlank() }
            return UpdateInfo(
                version = version,
                versionCode = 0,
                title = json.optString("name").ifBlank { "普院生活 $version" },
                notes = notes,
                pageUrl = panLink ?: htmlUrl.orEmpty(),
                apkUrl = if (panLink != null) null
                else asset?.optString("browser_download_url")?.takeIf { it.isNotBlank() },
                sha256 = digest.removePrefix("sha256:").takeIf { it.length == 64 },
                sizeBytes = asset?.optLong("size", 0L) ?: 0L,
                // GitHub Release 没有「最低支持版本」这个概念，一律非强制；
                // 要强制更新就改用自建清单，用 minSupportedVersionCode 表达。
                force = false,
                newer = isNewerThan(0, version, currentVersionCode, currentVersion),
                githubUrl = htmlUrl,
                panUrl = panLink,
            )
        }

        /**
         * 挑一个 APK。仓库里往往同时挂着 debug 包和正式包，而 debug 包签名不同，
         * 装上会直接失败（或者把用户的数据覆盖没），所以必须先排除掉。
         */
        private fun pickApk(assets: JSONArray?): JSONObject? {
            if (assets == null) return null
            val apks = (0 until assets.length())
                .mapNotNull { assets.optJSONObject(it) }
                .filter { it.optString("name").endsWith(".apk", ignoreCase = true) }
            val release = apks.filter { asset ->
                val name = asset.optString("name").lowercase()
                !name.contains("debug") && !name.contains("test") && !name.contains("demo")
            }
            val pool = release.ifEmpty { apks }
            return pool.firstOrNull { it.optString("name").contains("app", ignoreCase = true) } ?: pool.firstOrNull()
        }

        /** 两边都有 versionCode 就按它比，否则退回版本名逐段比。 */
        private fun isNewerThan(
            candidateCode: Int,
            candidateVersion: String,
            currentCode: Int,
            currentVersion: String,
        ): Boolean = if (candidateCode > 0 && currentCode > 0) {
            candidateCode > currentCode
        } else {
            isNewer(candidateVersion, currentVersion)
        }
    }
}
