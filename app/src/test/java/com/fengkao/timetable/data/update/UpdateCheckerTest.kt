package com.fengkao.timetable.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 更新解析的单测。
 *
 * 这块出错代价最高：推一个版本倒退的包，用户点「更新」等于降级；
 * 推一个 sha256 对不上的包，用户装到一半报「解析包时出现问题」，只会以为软件坏了。
 * 所以解析必须走纯函数 + 用例覆盖，不靠跑到界面上肉眼验。
 */
class UpdateCheckerTest {

    private fun manifest(
        versionName: String = "1.0.1",
        versionCode: Int = 10001,
        minSupported: Int = 0,
        apkUrl: String = "https://example.com/puyuan-1.0.1.apk",
        sha256: String = "",
        size: Long = 13561359,
    ) = """
        {
          "versionName": "$versionName",
          "versionCode": $versionCode,
          "minSupportedVersionCode": $minSupported,
          "apkUrl": "$apkUrl",
          "sha256": "$sha256",
          "size": $size,
          "notes": "- 修复咖啡专业班级课表\n- 优化下载速度"
        }
    """.trimIndent()

    @Test
    fun manifestNewerByVersionCode() {
        val info = UpdateChecker.parseManifest(manifest(), currentVersion = "1.0.0", currentVersionCode = 10000)
        assertTrue(info.newer)
        assertEquals("1.0.1", info.version)
        assertEquals(10001, info.versionCode)
        assertEquals(13561359L, info.sizeBytes)
        assertNull(info.sha256)
        assertFalse(info.force)
    }

    /** 同版本号不能报「有新版本」，否则每次冷启动都弹窗。 */
    @Test
    fun manifestSameVersionIsNotNewer() {
        val info = UpdateChecker.parseManifest(manifest(), currentVersion = "1.0.1", currentVersionCode = 10001)
        assertFalse(info.newer)
    }

    /** 版本清单比本机还旧（回滚发布）时不能提示更新。 */
    @Test
    fun manifestOlderVersionIsNotNewer() {
        val info = UpdateChecker.parseManifest(
            manifest(versionName = "0.9.9", versionCode = 9999),
            currentVersion = "1.0.1",
            currentVersionCode = 10001,
        )
        assertFalse(info.newer)
    }

    /** 当前版本低于最低支持版本 → 强制更新，弹窗不给「不再提示」。 */
    @Test
    fun manifestBelowMinSupportedIsForced() {
        val info = UpdateChecker.parseManifest(
            manifest(versionCode = 10100, minSupported = 10050),
            currentVersion = "1.0.0",
            currentVersionCode = 10000,
        )
        assertTrue(info.force)
        assertTrue(info.newer)
    }

    @Test
    fun manifestSha256OnlyAcceptedWhenFullLength() {
        val good = "a".repeat(64)
        assertEquals(good, UpdateChecker.parseManifest(manifest(sha256 = good), "1.0.0", 10000).sha256)
        // 长度不对就当没给，别拿它去校验
        assertNull(UpdateChecker.parseManifest(manifest(sha256 = "abc"), "1.0.0", 10000).sha256)
    }

    @Test
    fun manifestWithoutApkUrlHasNoDirectLink() {
        val info = UpdateChecker.parseManifest(manifest(apkUrl = ""), "1.0.0", 10000)
        assertNull(info.apkUrl)
    }

    /** 清单里没有 versionCode 时退回版本名逐段比较。 */
    @Test
    fun manifestFallsBackToVersionName() {
        val info = UpdateChecker.parseManifest(manifest(versionName = "1.2.0"), "1.1.9", 0)
        assertTrue(info.newer)
    }

    private fun githubRelease(tag: String = "v1.0.1") = """
        {
          "tag_name": "$tag",
          "name": "普院生活 1.0.1",
          "body": "### 修复\n- 咖啡专业班级课表",
          "html_url": "https://github.com/jiege/puyuan/releases/tag/$tag",
          "assets": [
            {"name": "app-release-debug.apk", "size": 14000000,
             "browser_download_url": "https://github.com/jiege/puyuan/releases/download/$tag/app-release-debug.apk"},
            {"name": "app-release.apk", "size": 13561359,
             "digest": "sha256:${"b".repeat(64)}",
             "browser_download_url": "https://github.com/jiege/puyuan/releases/download/$tag/app-release.apk"}
          ]
        }
    """.trimIndent()

    @Test
    fun githubReleaseParsesAssetAndDigest() {
        val info = UpdateChecker.parseGithubRelease(githubRelease(), "1.0.0", 10000)
        assertTrue(info.newer)
        assertEquals("1.0.1", info.version)
        assertEquals("app-release.apk", info.apkUrl!!.substringAfterLast('/'))
        assertEquals("b".repeat(64), info.sha256)
        assertEquals(13561359L, info.sizeBytes)
        assertEquals("https://github.com/jiege/puyuan/releases/tag/v1.0.1", info.pageUrl)
    }

    /** 仓库里同时挂了 debug 包时，要挑名字带 app 的那个正式包。 */
    @Test
    fun githubReleasePrefersAppApk() {
        val info = UpdateChecker.parseGithubRelease(githubRelease(), "1.0.0", 10000)
        assertTrue(info.apkUrl!!.contains("app-release.apk"))
        assertFalse(info.apkUrl!!.contains("debug"))
    }

    /**
     * Release 说明里带网盘链接时，客户端要改走「打开网盘页」，并且**清掉** APK 直链——
     * 留着直链会让用户点「下载并安装」后卡在 0%，比不给入口更难受。
     */
    @Test
    fun panLinkInNotesOverridesApkAsset() {
        val body = githubRelease().replace(
            "\"body\": \"### 修复",
            "\"body\": \"下载：https://pan.quark.cn/s/abc123def ### 修复",
        )
        val info = UpdateChecker.parseGithubRelease(body, "1.0.0", 10000)
        assertNull(info.apkUrl)
        assertEquals("https://pan.quark.cn/s/abc123def", info.pageUrl)
        assertTrue(info.notes.contains("pan.quark.cn"))
    }

    /** 说明里没有网盘链接时维持原行为，仍然走 Release 资产直链。 */
    @Test
    fun githubReleaseKeepsAssetWhenNoPanLink() {
        assertTrue(UpdateChecker.parseGithubRelease(githubRelease(), "1.0.0", 10000).apkUrl != null)
    }

    @Test
    fun githubReleaseWithoutDigestSkipsVerification() {
        // 2025 年之前的 Release 没有 digest 字段，此时只能不校验
        val body = githubRelease().replace("\"digest\": \"sha256:" + "b".repeat(64) + "\",", "")
        assertNull(UpdateChecker.parseGithubRelease(body, "1.0.0", 10000).sha256)
    }

    @Test
    fun normalizeVersionStripsPrefixAndSuffix() {
        assertEquals("1.2.0", UpdateChecker.normalizeVersion("v1.2.0"))
        assertEquals("1.2.0", UpdateChecker.normalizeVersion("1.2.0-beta"))
        assertEquals("1.3", UpdateChecker.normalizeVersion("V1.3"))
    }

    @Test
    fun isNewerComparesSegmentBySegment() {
        assertTrue(UpdateChecker.isNewer("1.3", "1.2.9"))
        assertTrue(UpdateChecker.isNewer("1.2.10", "1.2.9"))
        assertFalse(UpdateChecker.isNewer("1.2.0", "1.2.0"))
        assertFalse(UpdateChecker.isNewer("1.1.9", "1.2"))
        // 解析不出来宁可当「不是新版」，也不推假更新
        assertFalse(UpdateChecker.isNewer("abc", "1.0.0"))
    }

    /** 同一个包名、两套签名，系统会拒绝覆盖安装——这条是给以后维护的人看的。 */
    @Test
    fun sizeFormatter() {
        assertEquals("12.9 MB", com.fengkao.timetable.ui.update.formatSize(13561359))
        assertEquals("1 KB", com.fengkao.timetable.ui.update.formatSize(1024))
    }
}
