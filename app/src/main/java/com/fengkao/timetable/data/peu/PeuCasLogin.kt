package com.fengkao.timetable.data.peu

import android.util.Base64
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 一次页面请求的现场：状态码、最终地址（跟随重定向后）、响应体。 */
internal class CasFetch(val code: Int, val url: String, val body: String) {
    /** 登录成功会被 CAS 302 到教务域，据此判定票是否换到。 */
    val landedOnJwxt: Boolean get() = url.contains("jwxt.peu.edu.cn")
}

/**
 * 认证页解析。全部是纯字符串函数，方便单测覆盖各种页面形态。
 *
 * 之所以不再用一条写死的正则：`pwdEncryptSalt` 在页面里是无 name 的隐藏域，
 * 属性顺序、引号风格、压缩程度都由服务端决定，写死一种顺序必然在某次改版后失效。
 */
internal object CasPage {

    private val INPUT_TAG = Regex("<input[^>]*>", RegexOption.IGNORE_CASE)
    private val ID_SALT = Regex("id\\s*=\\s*[\"']?pwdEncryptSalt[\"']?", RegexOption.IGNORE_CASE)
    private val VALUE_ATTR = Regex("value\\s*=\\s*[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE)
    private val NAME_ATTR = Regex("name\\s*=\\s*[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE)
    private val JS_ASSIGN =
        Regex("pwdEncryptSalt[\"']?\\s*[=:]\\s*[\"']([A-Za-z0-9+/=_\\-]{4,})[\"']", RegexOption.IGNORE_CASE)
    private val FORM = Regex("<form[\\s\\S]*?</form>", RegexOption.IGNORE_CASE)
    private val TITLE = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    /** 抠 pwdEncryptSalt，按「标签内 → 标签邻域 → JS 变量」三级兜底。 */
    fun salt(html: String): String? {
        for (tag in INPUT_TAG.findAll(html).map { it.value }) {
            if (!ID_SALT.containsMatchIn(tag)) continue
            val v = VALUE_ATTR.find(tag)?.groupValues?.get(1)
            if (!v.isNullOrBlank()) return v
        }
        // 属性顺序被改成 value 在前，或者 id 与 value 跨标签时，退化成邻域查找
        val idx = html.indexOf("pwdEncryptSalt")
        if (idx >= 0) {
            val window = html.substring(idx, minOf(html.length, idx + 300))
            val v = VALUE_ATTR.find(window)?.groupValues?.get(1)
            if (!v.isNullOrBlank()) return v
        }
        // 少数主题把盐值直接写进脚本变量
        JS_ASSIGN.find(html)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.let { return it }
        return null
    }

    /** 页面上有四个表单（扫码/指纹/动态码/账号密码），只认含 saltPassword 的那个。 */
    fun passwordFormFields(html: String): LinkedHashMap<String, String>? {
        val form = FORM.findAll(html).map { it.value }.firstOrNull { it.contains("saltPassword") } ?: return null
        val fields = LinkedHashMap<String, String>()
        for (tag in INPUT_TAG.findAll(form).map { it.value }) {
            val name = NAME_ATTR.find(tag)?.groupValues?.get(1) ?: continue
            if (name.isBlank() || name == "rememberMe") continue
            fields[name] = VALUE_ATTR.find(tag)?.groupValues?.get(1) ?: ""
        }
        return fields
    }

    fun title(html: String): String =
        TITLE.find(html)?.groupValues?.get(1)?.replace(Regex("\\s+"), " ")?.trim()?.take(28) ?: ""

    /** 把一次失败请求压成一句人话，直接显示在获取日志里。 */
    fun diagnose(page: CasFetch): String {
        val sb = StringBuilder()
        sb.append("HTTP ").append(page.code)
        sb.append("，").append(page.body.length).append(" 字符")
        if (page.code in 300..399) sb.append("，被重定向到 ").append(hostOf(page.url))
        val t = title(page.body)
        if (t.isNotBlank()) sb.append("，标题「").append(t).append("」")
        hint(page.body)?.let { sb.append("，").append(it) }
        when {
            page.body.isBlank() -> sb.append("，响应为空，可能被网络或网关拦截")
            salt(page.body) == null -> sb.append("，片段「").append(snippet(page.body)).append("」")
        }
        return sb.toString()
    }

    /** 服务端在某些状态下会换一张页，这些关键词能直接说清是什么状态。 */
    private fun hint(html: String): String? = when {
        html.contains("访问过于频繁") || html.contains("请求过于频繁") -> "服务端提示访问频繁，可能已限流"
        html.contains("维护") -> "提示维护中"
        html.contains("WebVPN") || html.contains("webvpn") -> "疑似校外访问限制页"
        html.contains("sliderCaptcha") || html.contains("滑动验证") -> "页面要求滑块验证"
        else -> null
    }

    private fun hostOf(url: String): String {
        val start = url.indexOf("://")
        val rest = if (start >= 0) url.substring(start + 3) else url
        return rest.substringBefore('/')
    }

    private fun snippet(html: String): String =
        html.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim().take(60)
}

/**
 * 普洱学院金智 authserver（CAS）登录。
 *
 * 教务系统自带的正方登录页 `/jwglxt/xtgl/login_slogin.html` 在本校被关闭
 * （无 Referer 直接 403，有 Referer 则 302 到 authserver），所以账号密码必须
 * 走统一身份认证，拿到 ticket 后由 jwxt 换出自己的 JSESSIONID。
 *
 * 关键点（都是实测出来的，缺一个就登不上）：
 * 1. POST 必须带 `service` 参数，否则 webflow 找不到流程状态直接 500
 * 2. 表单必须提交 `cllt=userNameLogin`，否则服务端不知道走哪条认证分支，静默弹回登录页
 * 3. 页面上有 4 个表单（扫码/指纹/动态码/账号密码），必须锁定含 `saltPassword` 的那个
 * 4. 密码加密：明文 = 64 位随机串 + 密码，AES-128-CBC-PKCS5(key=salt, iv=随机16)，Base64
 *    —— 服务端只截取第 64 字节之后的密码，所以 iv 随便填不影响校验，但 key 必须等于 salt
 * 5. 同一域名下有两个同名 JSESSIONID（Path=/sso 与 Path=/jwglxt），CookieJar 必须保留 path
 *
 * 本类不自己持有 CookieJar：调用方传入已配置 CookieJar 的 OkHttpClient，
 * 登录成功后会话自然落在那个 jar 里，后续正方接口直接复用。
 */
object PeuCasLogin {

    private const val AUTH = "https://authserver.peu.edu.cn"
    private const val JWXT = "https://jwxt.peu.edu.cn"
    private const val SERVICE = "https%3A%2F%2Fjwxt.peu.edu.cn%2Fsso%2Fjziotlogin"

    /** 带 service 的登录地址；不带 service 会 500 */
    private val LOGIN_URL = "$AUTH/authserver/login?service=$SERVICE"

    private const val UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/131.0.0.0 Mobile Safari/537.36"

    private const val ACCEPT =
        "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8"

    /**
     * 登录并把会话写进 client 的 CookieJar。
     *
     * @return 失败时带可直接展示给用户的中文原因。
     */
    fun login(client: OkHttpClient, account: String, password: String): Result<Unit> = runCatching {
        if (account.isBlank() || password.isBlank()) error("请输入学号和密码")

        // 三条取页路径，找到含盐的那张为止：
        // 1) 教务的单点入口——浏览器的真实走法，会先下发 route cookie 再 302 到 CAS
        // 2) 直接敲 CAS 登录页
        // 3) 再敲一次，排除残留会话或单次网关抽风
        val steps = listOf(
            "教务单点入口" to "$JWXT/sso/jziotlogin",
            "CAS 直连" to LOGIN_URL,
            "CAS 重试" to LOGIN_URL,
        )
        val attempts = ArrayList<String>()
        var page: CasFetch? = null
        var salt: String? = null
        for ((index, step) in steps.withIndex()) {
            val (label, url) = step
            val fetched = runCatching { fetch(client, url) }.getOrNull()
            if (fetched == null) {
                attempts += "${index + 1}) $label → 请求未完成（连接失败或超时）"
                continue
            }
            if (page == null) page = fetched
            val s = if (fetched.url.contains("authserver")) CasPage.salt(fetched.body) else null
            attempts += "${index + 1}) $label → " + CasPage.diagnose(fetched)
            if (s != null) {
                page = fetched
                salt = s
                break
            }
        }
        val landing = page ?: CasFetch(0, LOGIN_URL, "")
        // 失败时把三条路径各自的现场都列出来。只显示第一条的话，分不清是单点入口
        // 被网关拦下、还是 CAS 本身不通——上次那张「73015 字符 / 教务管理系统」的
        // 维护页就只反映了第一条，后两条为什么失败全被盖住了。
        val usableSalt = salt ?: error(
            "登录页没有 pwdEncryptSalt\n" + attempts.joinToString("\n")
        )

        val fields = CasPage.passwordFormFields(landing.body)
            ?: error("登录页里找不到账号密码表单（" + CasPage.diagnose(landing) + "）")

        fields["cllt"] = "userNameLogin"
        fields["username"] = account.trim()
        fields["password"] = encryptPassword(password, usableSalt)

        // 提交到带 service 的那个地址，与浏览器提交当前页一致
        val submitUrl = landing.url.takeIf { it.contains("authserver") && it.contains("login") } ?: LOGIN_URL
        val result = postForm(client, submitUrl, fields)

        if (result.body.contains("用户名或者密码错误") ||
            result.body.contains("密码错误") ||
            result.body.contains("用户名或密码")
        ) {
            error("学号或密码不正确")
        }
        // 提交后还停在登录页：服务端没认这次请求，把现场带出来，
        // 不再用「验证码」字样判断——登录页本身就有验证码元素，那样必然误报。
        if (!result.landedOnJwxt && CasPage.salt(result.body) != null) {
            error("提交后被退回登录页（" + CasPage.diagnose(result) + "）")
        }

        // 最终以教务首页能否打开为准：CAS 换票成功才会落到 initMenu
        if (!hasSession(client)) {
            error("登录没拿到教务会话（" + CasPage.diagnose(result) + "）")
        }
    }

    /** 用教务首页探活；个人信息接口会返回 null，不能用来判断登录态 */
    fun hasSession(client: OkHttpClient): Boolean = runCatching {
        val html = fetch(client, "$JWXT/jwglxt/xtgl/index_initMenu.html?jsdm=xs").body
        html.contains("教务管理系统") || html.contains("initMenu")
    }.getOrDefault(false)

    fun clear() { /* 会话由调用方的 CookieJar 持有，这里没有可清的东西 */ }

    private fun fetch(client: OkHttpClient, url: String): CasFetch {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Accept", ACCEPT)
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .get()
            .build()
        return client.newCall(req).execute().use { r ->
            CasFetch(r.code, r.request.url.toString(), r.body?.string().orEmpty())
        }
    }

    private fun postForm(client: OkHttpClient, url: String, fields: Map<String, String>): CasFetch {
        val body = FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()
        val req = Request.Builder()
            .url(url)
            .post(body)
            .header("User-Agent", UA)
            .header("Accept", ACCEPT)
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .header("Referer", url)
            .header("Origin", AUTH)
            .build()
        return client.newCall(req).execute().use { r ->
            CasFetch(r.code, r.request.url.toString(), r.body?.string().orEmpty())
        }
    }

    // ---- 金智 encrypt.js 的等价实现 ----

    /** 48 个字符，剔掉了容易看错的 I/O/l/o/0/1/9 */
    private const val CHARS = "ABCDEFGHJKMNPQRSTWXYZabcdefhijkmnprstwxyz2345678"

    private fun random(n: Int): String {
        val sb = StringBuilder(n)
        repeat(n) { sb.append(CHARS.random()) }
        return sb.toString()
    }

    internal fun encryptPassword(password: String, salt: String): String {
        val plain = random(64) + password
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(salt.toByteArray(Charsets.UTF_8), "AES"),
            IvParameterSpec(random(16).toByteArray(Charsets.UTF_8)),
        )
        return Base64.encodeToString(cipher.doFinal(plain.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }
}
