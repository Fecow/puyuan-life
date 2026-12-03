package com.fengkao.timetable.data.peu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 认证页解析的确定性验证。
 *
 * 这些用例覆盖的都是真实页面里出现过的形态：属性顺序、引号风格、压缩程度
 * 由服务端决定，任何一条写死的正则都会在某次改版后失效。
 */
class CasPageTest {

    /** 2026-11-29 实测的页面结构，原样摘录。 */
    private val realPage = """
        <!DOCTYPE html><html class="root-main">
        <!-- 移动端 --><head><title>统一身份认证平台</title></head>
        <body>
        <form id="pwdFromId" action="/authserver/login" method="post">
          <input type="hidden" id="cllt" name="cllt" value="dynamicLogin" />
          <input type="hidden" id="dllt" name="dllt" value="generalLogin" />
          <input type="hidden" id="captcha_input" value="" />
          <input type="hidden" id="pwdEncryptSalt" value="kpKosOfXc3nBobzz" />
          <input type="hidden" name="execution" value="e1s1" />
        </form>
        <form id="pwdFromId2" action="/authserver/login" method="post">
          <input type="hidden" name="_eventId" value="submit" />
          <input type="hidden" id="lt" name="lt" value="" />
          <input type="hidden" id="cllt" name="cllt" value="userNameLogin" />
          <input type="hidden" id="dllt" name="dllt" value="generalLogin" />
          <input type="hidden" id="captcha_input" value="" />
          <input type="hidden" id="pwdEncryptSalt" value="kpKosOfXc3nBobzz" />
          <input type="hidden" name="execution" value="e1s1" />
          <input type="text" id="username" name="username" value="" />
          <input type="password" id="password" name="password" />
          <input type="hidden" id="saltPassword" name="password">
          <input type="checkbox" name="rememberMe" value="true" />
        </form>
        </body></html>
    """.trimIndent()

    @Test
    fun extractsSaltFromRealPageMarkup() {
        assertEquals("kpKosOfXc3nBobzz", CasPage.salt(realPage))
    }

    @Test
    fun extractsSaltWhenValueComesBeforeId() {
        val html = """<input type="hidden" value="abc123XY" id="pwdEncryptSalt" />"""
        assertEquals("abc123XY", CasPage.salt(html))
    }

    @Test
    fun extractsSaltWithSingleQuotes() {
        val html = "<input type='hidden' id='pwdEncryptSalt' value='sQ9zTk2LmN' />"
        assertEquals("sQ9zTk2LmN", CasPage.salt(html))
    }

    @Test
    fun extractsSaltFromMinifiedMarkup() {
        // 属性值引号紧跟下一个属性名，中间没有空白
        val html = """<input type="hidden" id="pwdEncryptSalt"value="Zm9vYmFyMTIz"/>"""
        assertEquals("Zm9vYmFyMTIz", CasPage.salt(html))
    }

    @Test
    fun extractsSaltFromScriptVariable() {
        val html = """<script>var pwdEncryptSalt = "Jh8kLm3NpQ";</script>"""
        assertEquals("Jh8kLm3NpQ", CasPage.salt(html))
    }

    @Test
    fun returnsNullWhenSaltMissing() {
        val html = "<html><head><title>访问受限</title></head><body>请稍后再试</body></html>"
        assertNull(CasPage.salt(html))
    }

    @Test
    fun locksTheFormContainingSaltPassword() {
        val fields = CasPage.passwordFormFields(realPage)
        assertNotNull(fields)
        // 动态码表单的 cllt 是 dynamicLogin，必须选中账号密码那个
        assertEquals("userNameLogin", fields!!["cllt"])
        assertEquals("e1s1", fields["execution"])
        // rememberMe 独立处理，不随表单提交
        assertFalse(fields.containsKey("rememberMe"))
    }

    @Test
    fun returnsNullWhenNoPasswordForm() {
        val html = """<form><input name="only" value="1" /></form>"""
        assertNull(CasPage.passwordFormFields(html))
    }

    @Test
    fun diagnoseExplainsEmptyBody() {
        val text = CasPage.diagnose(CasFetch(200, "https://authserver.peu.edu.cn/authserver/login", ""))
        assertTrue(text.contains("HTTP 200"))
        assertTrue(text.contains("响应为空"))
    }

    @Test
    fun diagnoseReportsRedirectTarget() {
        val text = CasPage.diagnose(CasFetch(302, "https://example.edu.cn/notice", "<html></html>"))
        assertTrue(text.contains("302"))
        assertTrue(text.contains("example.edu.cn"))
    }

    @Test
    fun diagnoseFlagsRateLimitPage() {
        val html = "<html><head><title>提示</title></head><body>访问过于频繁，请稍后再试</body></html>"
        val text = CasPage.diagnose(CasFetch(200, "https://authserver.peu.edu.cn/authserver/login", html))
        assertTrue(text.contains("限流"))
    }

    @Test
    fun diagnoseKeepsTitleAndSnippet() {
        val html = "<html><head><title>统一身份认证平台</title></head><body><p>系统升级中</p></body></html>"
        val text = CasPage.diagnose(CasFetch(401, "https://authserver.peu.edu.cn/authserver/login", html))
        assertTrue(text.contains("统一身份认证平台"))
        assertTrue(text.contains("401"))
    }
}
