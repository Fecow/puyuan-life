package com.fengkao.timetable.data.grades

import android.content.Context
import com.fengkao.timetable.data.TermCalculator
import com.fengkao.timetable.data.TermSpec
import com.fengkao.timetable.data.model.CachedSchedule
import com.fengkao.timetable.data.peu.PeuCasLogin
import com.fengkao.timetable.data.schedule.ClassCode
import com.fengkao.timetable.data.schedule.ClassDirectory
import com.fengkao.timetable.data.schedule.ClassOption
import com.fengkao.timetable.data.schedule.ClassTimetable
import com.fengkao.timetable.data.schedule.MajorOption
import com.fengkao.timetable.data.schedule.WebScheduleParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.util.concurrent.ConcurrentHashMap

/**
 * 普洱学院教务直连登录 + 成绩查询。
 *
 * 登录协议参考 zfn_api：login_getPublicKey → login_slogin；成绩接口参考
 * `cjcx/cjcx_cxXsgrcj.html?doType=query&gnmkdm=N305005`。
 * 仅保存成绩，不持久化教务密码。
 */
class GradeRepository(
    private val context: Context,
    baseClient: OkHttpClient = OkHttpClient.Builder().build(),
    private val sessionStore: AcademicSessionStore? = null,
) {

    sealed interface Outcome {
        data class Success(
            val snapshot: GradeSnapshot? = null,
            val schedule: CachedSchedule? = null,
        ) : Outcome
        data class Failure(val message: String) : Outcome
    }

    @Volatile private var sessionReady = false

    private val cookieJar = MemoryCookieJar()
    private val sharedClient = baseClient
    private val client = baseClient.newBuilder()
        .cookieJar(cookieJar)
        .followRedirects(true)
        .build()

    @Volatile
    private var lastGradeEndpoint: String? = null

    /**
     * 成绩查询这一路走过的 HTTP 码。原来所有 IOException 都被压成「网络连接失败」，
     * 状态码、重定向次数全丢掉，等于没有诊断信息；这里记下来拼进提示。
     */
    @Volatile
    private var gradeTrace: String = ""

    /** 一天最多 13 节，节次位掩码按 1..13 展开 */
    private val maxSections = 13

    fun lastConfirmedGradeEndpoint(): String? = lastGradeEndpoint

    fun hasSession(): Boolean = sessionReady

    /** 进程重启后内存 Cookie 会丢失；用本机保存的加密凭据静默恢复会话。 */
    suspend fun ensureSession(account: String, password: String): ApiResult<Unit> {
        if (sessionReady) return ApiResult.Ok(Unit)
        if (account.isBlank() || password.isBlank()) {
            return ApiResult.Err("请先在“我的 → 校园服务账户 → 教务系统账户”登录教务系统")
        }
        val outcome = loginAndFetch(account, password, includeSchedule = false)
        return if (sessionReady) ApiResult.Ok(Unit)
        else ApiResult.Err((outcome as? Outcome.Failure)?.message ?: "教务会话恢复失败")
    }

    suspend fun loginAndFetch(
        account: String,
        password: String,
        includeSchedule: Boolean = false,
    ): Outcome = withContext(Dispatchers.IO) {
        if (account.isBlank() || password.isBlank()) return@withContext Outcome.Failure("请输入学号和密码")
        try {
            val base = "https://jwxt.peu.edu.cn/jwglxt/"
            // 本校正方自带登录页已关闭（无 Referer 403、有 Referer 302 到 authserver），
            // 账号密码必须走金智 CAS。登录成功后会话直接落在本仓库的 CookieJar 里，
            // 下面的课表与成绩接口逻辑保持原样即可复用。
            // 重新登录前先丢掉上一次的会话：会话过期后旧 JSESSIONID 还挂在 jar 里，
            // 带着它去取登录页会拿到与预期不同的页面。
            cookieJar.clear()
            sessionReady = false
            PeuCasLogin.login(client, account.trim(), password)
                .exceptionOrNull()
                ?.let { return@withContext Outcome.Failure(it.message ?: "教务登录失败") }
            sessionReady = true
            sessionStore?.saveCookieHeader(cookieJar.header("jwxt.peu.edu.cn"))
            val term = TermCalculator.autoTerm()
            val xqm = when (term.term) { 1 -> "3"; 2 -> "12"; else -> "3" }
            var schedule: CachedSchedule? = null
            if (includeSchedule) {
                val scheduleForm = FormBody.Builder()
                    .add("xnm", term.xnm.toString())
                    .add("xqm", xqm)
                    .build()
                val scheduleResp = client.newCall(
                    Request.Builder()
                        .url(base + "kbcx/xskbcx_cxXsKb.html?gnmkdm=N2151")
                        .header("Referer", base + "kbcx/xskbcx_cxXskbcxIndex.html?gnmkdm=N2151")
                        .header("X-Requested-With", "XMLHttpRequest")
                        .post(scheduleForm)
                        .build()
                ).execute()
                val scheduleBody = scheduleResp.body?.string().orEmpty()
                if (scheduleBody.contains("login_slogin") || scheduleBody.contains("用户登录")) {
                    return@withContext Outcome.Failure("教务会话已失效，请重新登录")
                }
                val scheduleJson = runCatching { JSONObject(scheduleBody) }.getOrNull()
                if (scheduleJson != null) {
                    val wrappedSchedule = JSONObject()
                        .put("xnm", term.xnm)
                        .put("xqm", xqm)
                        .put("data", scheduleJson.toString())
                    schedule = WebScheduleParser.parse(wrappedSchedule)
                }
                if (schedule == null) return@withContext Outcome.Failure("没有读取到课表，请稍后重试")
            }
            val form = FormBody.Builder()
                .add("xnm", term.xnm.toString())
                .add("xqm", xqm)
                // 抓包原样字段：四个空参数照抄。
                // sortName 抓包文本是 `queryModel.sortName=+`，在表单编码里 `+` 代表空格，
                // 所以真实值是一个空格；FormBody 会把空格编码回 `+`，与浏览器一致。
                .add("sfzgcj", "")
                .add("cxbkjcgj", "")
                .add("kcbj", "")
                .add("pkey", "")
                .add("_search", "false")
                .add("nd", System.currentTimeMillis().toString())
                .add("queryModel.showCount", "100")
                .add("queryModel.currentPage", "1")
                .add("queryModel.sortName", " ")
                .add("queryModel.sortOrder", "asc")
                .add("time", "0")
                .build()
            val gradeResp = client.newCall(
                Request.Builder()
                    .url(base + "cjcx/cjcx_cxXsgrcj.html?doType=query&gnmkdm=N305005")
                    .header("Referer", base + "cjcx/cjcx_cxDgXscj.html?gnmkdm=N305005&layout=default")
                    .header("X-Requested-With", "XMLHttpRequest")
                    .post(form)
                    .build()
            ).execute()
            val gradeBody = gradeResp.body?.string().orEmpty()
            val snapshot = if (gradeBody.contains("login_slogin") || gradeBody.contains("用户登录")) {
                null
            } else {
                val gradeJson = runCatching { JSONObject(gradeBody) }.getOrNull()
                if (gradeJson == null) null else {
                    val wrapped = JSONObject()
                        .put("xnm", term.xnm)
                        .put("xqm", xqm)
                        .put("data", gradeJson.toString())
                    GradeParser.parse(wrapped)
                }
            }
            if (snapshot == null && schedule == null) {
                return@withContext Outcome.Failure("当前学期暂无成绩，或成绩尚未公布")
            }
            Outcome.Success(snapshot = snapshot, schedule = schedule)
        } catch (e: Exception) {
            Outcome.Failure(e.message ?: "登录或读取成绩失败")
        }
    }

    /**
     * 临时接口自检：对每个功能的候选接口打一次，记录 HTTP 状态与前 1200 字符原始响应。
     * 只做查询类请求，不改数据。用完即可删除。
     */
    suspend fun probeEndpoints(): String = withContext(Dispatchers.IO) {
        val term = TermCalculator.autoTerm()
        val xqm = when (term.term) { 1 -> "3"; 2 -> "12"; else -> "3" }
        val gradeForm = FormBody.Builder()
            .add("xnm", term.xnm.toString()).add("xqm", xqm).add("kcmc", "")
            .add("_search", "false").add("nd", System.currentTimeMillis().toString())
            .add("queryModel.showCount", "200").add("queryModel.currentPage", "1")
            .add("queryModel.sortName", "").add("queryModel.sortOrder", "asc").build()
        val examForm = FormBody.Builder()
            .add("xnm", term.xnm.toString()).add("xqm", xqm)
            .add("_search", "false").add("nd", System.currentTimeMillis().toString())
            .add("queryModel.showCount", "200").add("queryModel.currentPage", "1")
            .add("queryModel.sortName", "").add("queryModel.sortOrder", "asc").build()
        val noticeForm = FormBody.Builder()
            .add("sfyy", "0").add("flag", "1").add("_search", "false")
            .add("nd", System.currentTimeMillis().toString())
            .add("queryModel.showCount", "1000").add("queryModel.currentPage", "1").build()
        val emptyForm = FormBody.Builder().build()
        val choosedForm = FormBody.Builder()
            .add("xnm", term.xnm.toString()).add("xqm", xqm).build()
        val kbForm = FormBody.Builder()
            .add("xnm", term.xnm.toString()).add("xqm", xqm).build()

        val cases = listOf(
            Triple("成绩-个人(cjcx_cxDgXscj)", "cjcx/cjcx_cxDgXscj.html?doType=query&gnmkdm=N305005", gradeForm),
            Triple("成绩-学生个人(cjcx_cxXsgrcj)", "cjcx/cjcx_cxXsgrcj.html?doType=query&gnmkdm=N305005", gradeForm),
            Triple("考试(kwgl_kscx)", "kwgl/kscx_cxXsksxxIndex.html?doType=query&gnmkdm=N358105", examForm),
            Triple("学业生涯(xsxy)", "xsxy/xsxyqk_cxXsxyqkIndex.html?gnmkdm=N105515&layout=default", emptyForm),
            Triple("通知(xtgl_cxDbsy)", "xtgl/index_cxDbsy.html?doType=query", noticeForm),
            Triple("对照-已选课程", "xsxk/zzxkyzb_cxZzxkYzbChoosedDisplay.html?gnmkdm=N253512", choosedForm),
            Triple("对照-课表", "kbcx/xskbcx_cxXsKb.html?gnmkdm=N2151", kbForm),
        )

        val sb = StringBuilder()
        sb.appendLine("# 教务接口自检  term=${term.xnm} xqm=$xqm  sessionReady=$sessionReady")
        sb.appendLine()
        for ((name, path, form) in cases) {
            sb.appendLine("=== $name")
            sb.appendLine("POST $baseUrl$path")
            runCatching {
                val request = Request.Builder()
                    .url(baseUrl + path)
                    .header("Referer", baseUrl + "xtgl/index_initMenu.html")
                    .header("X-Requested-With", "XMLHttpRequest")
                    .post(form)
                    .build()
                client.newCall(request).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    sb.appendLine("HTTP ${resp.code}  length=${body.length}")
                    sb.appendLine(body.take(1200))
                }
            }.onFailure { sb.appendLine("EXCEPTION ${it.javaClass.simpleName}: ${it.message}") }
            sb.appendLine()
        }
        sb.toString()
    }

    sealed interface ApiResult<out T> {
        data class Ok<T>(val value: T) : ApiResult<T>
        data class Err(val message: String) : ApiResult<Nothing>
    }

    private val baseUrl = "https://jwxt.peu.edu.cn/jwglxt/"
    private val headers = mapOf(
        "Referer" to baseUrl + "xtgl/index_initMenu.html",
        "X-Requested-With" to "XMLHttpRequest",
    )

    private fun sessionError(): ApiResult.Err =
        if (sessionReady) ApiResult.Err("读取失败") else ApiResult.Err("请先在“我的 → 校园服务账户 → 教务系统账户”登录教务系统")

    private fun get(url: String): String = client.newCall(
        Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.get().build()
    ).execute().use { it.body?.string().orEmpty() }

    private fun post(url: String, form: FormBody): String = client.newCall(
        Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.post(form).build()
    ).execute().use { it.body?.string().orEmpty() }

    /**
     * 用本机保存的 Cookie 头发请求。
     *
     * 进程重启后 CookieJar 是空的，而登录密码不一定被记住（没勾选「记住密码」时
     * `settings.passwordEnc` 为空）。成绩页也是靠这一层兜底才不用每次重新登录。
     */
    private fun postWithCookie(cookie: String, url: String, form: FormBody): String = client.newCall(
        Request.Builder().url(url)
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .header("Cookie", cookie)
            .post(form).build()
    ).execute().use { it.body?.string().orEmpty() }

    /** 班级课表相关接口要求 Referer 指向该页面，带上别的会返回空数组。 */
    private val classPageReferer get() =
        baseUrl + "kbdy/bjkbdy_cxBjkbdyIndex.html?gnmkdm=N214505&layout=default"

    /** 专业表缓存，key = `学院|年级`。级联来回切不该重复打接口。 */
    private val majorsCache = ConcurrentHashMap<String, List<MajorOption>>()

    /** 班级全表缓存，key = `学院|年级`，存的是该年级下全部班级，未按专业过滤。 */
    private val classRosterCache = ConcurrentHashMap<String, List<RosterClass>>()

    /** `comm_cxBjdmList` 的原始一行。`zyh` 是四位短码，`zyhId` 才是接口主键。 */
    private data class RosterClass(
        val id: String,
        val name: String,
        val zyh: String,
        val zyhId: String,
    )

    private fun getWithCookie(cookie: String, url: String, referer: String = ""): String {
        val builder = Request.Builder().url(url)
            .apply { headers.forEach { (k, v) -> header(k, v) } }
        if (referer.isNotBlank()) builder.header("Referer", referer)
        if (cookie.isNotBlank()) builder.header("Cookie", cookie)
        return client.newCall(builder.get().build()).execute().use { it.body?.string().orEmpty() }
    }

    /** GET 请求，内存会话丢了就用本机保存的 Cookie 兜底。 */
    private suspend fun httpGetAuthed(url: String, referer: String = ""): String {
        if (sessionReady) {
            val builder = Request.Builder().url(url)
                .apply { headers.forEach { (k, v) -> header(k, v) } }
            if (referer.isNotBlank()) builder.header("Referer", referer)
            return client.newCall(builder.get().build()).execute().use { it.body?.string().orEmpty() }
        }
        val saved = sessionStore?.cookieHeader().orEmpty()
        if (saved.isBlank()) {
            throw IllegalStateException("请先在“我的 → 校园服务账户 → 教务系统账户”登录教务系统")
        }
        return getWithCookie(saved, url, referer)
    }

    private fun loginPage(body: String): Boolean =
        body.contains("login_slogin") || body.contains("用户登录")

    /** 考试信息，按指定学期查询。 */
    suspend fun fetchExams(term: TermSpec): ApiResult<List<ExamRecord>> = withContext(Dispatchers.IO) {
        if (!sessionReady) return@withContext sessionError()
        val xqm = when (term.term) { 1 -> "3"; 2 -> "12"; else -> "3" }
        val body = runCatching {
            post(
                baseUrl + "kwgl/kscx_cxXsksxxIndex.html?doType=query&gnmkdm=N358105",
                FormBody.Builder()
                    .add("xnm", term.xnm.toString())
                    .add("xqm", xqm)
                    // 抓包原样字段（2026-11-28 实测）：考试比成绩多五个空筛选条件。
                    // time 是查询计数器（抓包里逐次递增 0/1/2/3），不是筛选条件，保持一致即可。
                    .add("ksmcdmb_id", "")
                    .add("kch", "")
                    .add("kc", "")
                    .add("ksrq", "")
                    .add("kkbm_id", "")
                    .add("_search", "false")
                    .add("nd", System.currentTimeMillis().toString())
                    .add("queryModel.showCount", "100")
                    .add("queryModel.currentPage", "1")
                    .add("queryModel.sortName", " ")
                    .add("queryModel.sortOrder", "asc")
                    .add("time", "1")
                    .build(),
            )
        }.getOrElse { return@withContext ApiResult.Err(it.message ?: "读取考试信息失败") }
        if (loginPage(body)) {
            sessionReady = false
            return@withContext ApiResult.Err("教务会话已失效，请重新登录")
        }
        runCatching {
            val items = JSONObject(body).optJSONArray("items") ?: org.json.JSONArray()
            ApiResult.Ok((0 until items.length()).map { i ->
                val o = items.getJSONObject(i)
                ExamRecord(
                    title = o.optString("kcmc"),
                    time = o.optString("kssj"),
                    place = o.optString("cdmc"),
                    teacher = o.optString("jsxx"),
                    examName = o.optString("ksmc"),
                    credit = o.optString("xf"),
                )
            })
        }.getOrElse { ApiResult.Err(it.message ?: "考试信息解析失败") }
    }

    /** 已选课程。 */
    suspend fun fetchSelectedCourses(): ApiResult<List<SelectedCourse>> = withContext(Dispatchers.IO) {
        if (!sessionReady) return@withContext sessionError()
        val term = TermCalculator.autoTerm()
        val xqm = if (term.term == 1) "3" else "12"
        val body = runCatching {
            post(
                baseUrl + "xsxk/zzxkyzb_cxZzxkYzbChoosedDisplay.html?gnmkdm=N253512",
                FormBody.Builder()
                    .add("xkxnm", term.xnm.toString())
                    .add("xkxqm", xqm)
                    .build(),
            )
        }.getOrElse { return@withContext ApiResult.Err(it.message ?: "读取已选课程失败") }
        if (loginPage(body)) {
            sessionReady = false
            return@withContext ApiResult.Err("教务会话已失效，请重新登录")
        }
        runCatching {
            val array = org.json.JSONArray(body)
            ApiResult.Ok((0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                SelectedCourse(
                    courseId = o.optString("kch"),
                    classId = o.optString("jxb_id"),
                    doId = o.optString("do_jxb_id"),
                    title = o.optString("kcmc"),
                    teacher = o.optString("jsxx"),
                    credit = o.optString("xf"),
                    category = o.optString("kklxmc"),
                    place = cleanMultiValue(o.optString("jxdd")),
                    time = cleanMultiValue(o.optString("sksj")),
                )
            })
        }.getOrElse { ApiResult.Err(it.message ?: "已选课程解析失败") }
    }

    /** 退课。 */
    suspend fun dropCourse(course: SelectedCourse): ApiResult<String> = withContext(Dispatchers.IO) {
        if (!sessionReady) return@withContext sessionError()
        val term = TermCalculator.autoTerm()
        val xqm = if (term.term == 1) "3" else "12"
        val body = runCatching {
            post(
                baseUrl + "xsxk/zzxkyzb_tuikBcZzxkYzb.html?gnmkdm=N253512",
                FormBody.Builder()
                    .add("jxb_ids", course.doId).add("kch_id", course.courseId)
                    .add("xkxnm", term.xnm.toString()).add("xkxqm", xqm).build(),
            )
        }.getOrElse { return@withContext ApiResult.Err(it.message ?: "退课失败") }
        if (loginPage(body)) {
            sessionReady = false
            return@withContext ApiResult.Err("教务会话已失效，请重新登录")
        }
        if (body.contains("1") || body.contains("成功")) ApiResult.Ok("退课成功")
        else ApiResult.Err("退课失败：$body")
    }

    private fun parseHidden(html: String): MutableMap<String, String> {
        val result = mutableMapOf<String, String>()
        Regex("""<input[^>]*>""", RegexOption.IGNORE_CASE).findAll(html).forEach { m ->
            val tag = m.value
            val name = Regex("""name\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(tag)?.groupValues?.getOrNull(1) ?: return@forEach
            val value = Regex("""value\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE)
                .find(tag)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }.orEmpty()
            result[name] = value
        }
        return result
    }

    /** 已登录教务会话下重新读取成绩，不要求用户再次输入密码。 */
    suspend fun fetchGradesWithSession(): Outcome = fetchGrades(TermCalculator.autoTerm())

    suspend fun fetchGrades(term: TermSpec): Outcome = withContext(Dispatchers.IO) {
        val cookie = if (sessionReady) {
            cookieJar.header("jwxt.peu.edu.cn").ifBlank { sessionStore?.cookieHeader().orEmpty() }
        } else {
            sessionStore?.cookieHeader().orEmpty()
        }
        if (cookie.isBlank()) return@withContext Outcome.Failure("请先登录教务系统")
        val xqm = when (term.term) { 1 -> "3"; 2 -> "12"; else -> "3" }
        gradeTrace = ""
        try {
            val endpoint = discoverGradeEndpoint(cookie) { gradeTrace = "菜单页 HTTP $it" }
            lastGradeEndpoint = endpoint.queryUrl
            val form = FormBody.Builder()
                .add("xnm", term.xnm.toString())
                .add("xqm", xqm)
                // 抓包原样字段：四个空参数照抄。
                // sortName 抓包文本是 `queryModel.sortName=+`，在表单编码里 `+` 代表空格，
                // 所以真实值是一个空格；FormBody 会把空格编码回 `+`，与浏览器一致。
                .add("sfzgcj", "")
                .add("cxbkjcgj", "")
                .add("kcbj", "")
                .add("pkey", "")
                .add("_search", "false")
                .add("nd", System.currentTimeMillis().toString())
                .add("queryModel.showCount", "100")
                .add("queryModel.currentPage", "1")
                .add("queryModel.sortName", " ")
                .add("queryModel.sortOrder", "asc")
                .add("time", "0")
                .build()
            val page = sharedGet(endpoint.pageUrl, cookie)
            if (loginPage(page)) throw SessionExpiredException()
            var result = executeGradeQuery(endpoint.queryUrl, form, cookie, endpoint.pageUrl)
            // 已验证接口若返回 404（学校改了文件名），退回从页面地址推导的那条再试一次
            if (result.first == 404) {
                val derived = deriveQueryUrl(endpoint.pageUrl)
                if (derived != endpoint.queryUrl) {
                    gradeTrace += "，改试推导地址"
                    result = executeGradeQuery(derived, form, cookie, endpoint.pageUrl)
                }
            }
            val queryCode = result.first
            val body = result.second
            if (queryCode !in 200..299) throw java.io.IOException("HTTP $queryCode")
            if (loginPage(body)) throw SessionExpiredException()
            val htmlSnapshot = if (body.contains('<')) {
                GradeParser.parseHtml(body, term.xnm, term.term)
            } else {
                null
            }
            if (htmlSnapshot != null) return@withContext Outcome.Success(snapshot = htmlSnapshot)
            val json = runCatching { JSONObject(body) }.getOrNull()
            if (json != null) {
                val wrapped = JSONObject()
                    .put("xnm", term.xnm)
                    .put("xqm", xqm)
                    .put("data", json.toString())
                val snapshot = GradeParser.parse(wrapped)
                if (snapshot != null) return@withContext Outcome.Success(snapshot = snapshot)
            }
            val document = Jsoup.parse(body, endpoint.pageUrl)
            val hasTermSelectors = document.select("#xnm, #xqm").isNotEmpty()
            val hasEmptyNotice = document.body().text().let {
                it.contains("暂无成绩") || it.contains("没有成绩") || it.contains("未录入")
            }
            if (hasTermSelectors || hasEmptyNotice || body.isBlank()) {
                return@withContext Outcome.Success(
                    snapshot = GradeSnapshot(xnm = term.xnm, term = term.term, fetchedAt = System.currentTimeMillis())
                )
            }
            Outcome.Failure("成绩页面结构暂未适配，请使用网页导入反馈")
        } catch (_: SessionExpiredException) {
            invalidateSession()
            Outcome.Failure("教务登录状态已失效，请重新登录")
        } catch (e: java.io.IOException) {
            val detail = e.message ?: e.javaClass.simpleName
            val where = gradeTrace.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty()
            // 重定向超过 OkHttp 上限时给出可操作的结论，而不是让人对着「网络连接失败」猜
            if (detail.contains("Too many follow-up", ignoreCase = true) ||
                detail.contains("follow-up requests", ignoreCase = true)
            ) {
                Outcome.Failure("教务会话反复跳转，Cookie 已失效，请重新登录$where")
            } else {
                Outcome.Failure("网络连接失败：$detail$where")
            }
        } catch (_: Exception) {
            Outcome.Failure("成绩读取失败，请稍后重试")
        }
    }

    private data class GradeEndpoint(val pageUrl: String, val queryUrl: String)

    /** 2026-11-28 真实抓包验证可用的成绩数据接口。 */
    private val verifiedGradeQuery: String
        get() = "${baseUrl}cjcx/cjcx_cxXsgrcj.html?doType=query&gnmkdm=N305005"

    private fun discoverGradeEndpoint(cookie: String, trace: ((Int) -> Unit)? = null): GradeEndpoint {
        val menu = sharedGet(baseUrl + "xtgl/index_initMenu.html", cookie, trace)
        if (loginPage(menu)) throw SessionExpiredException()
        val document = Jsoup.parse(menu, baseUrl)
        val anchors = document.select("a[href]").map { it.absUrl("href") }.distinct()
        // 先按已知页面文件名精确匹配。原来只靠「文字包含成绩查询」，
        // 菜单里任何同名文字都会被选中，路径却可能指向不存在的旧版地址（实测拼出过 HTTP 404）。
        val knownPage = anchors.firstOrNull { url ->
            url.contains("cjcx_cxDgXscj", true) ||
                url.contains("cjcx_cxXsgrcj", true) ||
                url.contains("cjcx_cxXsKcList", true)
        }
        val byText = document.select("a[href]").firstOrNull { anchor ->
            val text = anchor.text()
            val url = anchor.absUrl("href")
            text.contains("成绩查询") ||
                ((url.contains("xscjcx", ignoreCase = true) || url.contains("cjcx", ignoreCase = true)) &&
                    url.contains("grcj", ignoreCase = true))
        }?.absUrl("href")
        val href = (knownPage ?: byText)
            ?.takeIf { runCatching { it.toHttpUrl().host == "jwxt.peu.edu.cn" }.getOrDefault(false) }
            ?: (baseUrl + "cjcx/cjcx_cxDgXscj.html?gnmkdm=N305005")
        // 数据接口固定用已验证的那条；菜单只用来定位页面地址（Referer 用）
        return GradeEndpoint(href, verifiedGradeQuery)
    }

    /** 从页面地址推导数据接口，仅在已验证接口返回 404 时兜底。 */


    /** 成绩查询请求；不抛异常，把状态码交给调用方决定是否换地址重试。 */
    private fun executeGradeQuery(
        url: String,
        form: FormBody,
        cookie: String,
        referer: String,
    ): Pair<Int, String> = sharedClient.newCall(
        Request.Builder()
            .url(url)
            .header("Cookie", cookie)
            .header("Referer", referer)
            .header("X-Requested-With", "XMLHttpRequest")
            .post(form)
            .build()
    ).execute().use { response ->
        gradeTrace += "，查询 HTTP ${response.code}"
        response.code to if (response.isSuccessful) response.body?.string().orEmpty() else ""
    }

    private fun sharedGet(url: String, cookie: String, trace: ((Int) -> Unit)? = null): String = sharedClient.newCall(
        Request.Builder()
            .url(url)
            .header("Cookie", cookie)
            .header("X-Requested-With", "XMLHttpRequest")
            .get()
            .build()
    ).execute().use { response ->
        trace?.invoke(response.code)
        if (!response.isSuccessful) throw java.io.IOException("HTTP ${response.code}")
        response.body?.string().orEmpty()
    }

    private class SessionExpiredException : Exception()

    private suspend fun invalidateSession() {
        sessionReady = false
        cookieJar.clear()
        sessionStore?.clear()
    }

    /** 学籍信息页与数据接口（2026-11-28 抓包实测，同一地址 GET 取页、POST 取数据）。 */
    private val profileUrl = baseUrl + "xsxxxggl/xsxxwh_cxCkDgxsxx.html?gnmkdm=N100801"

    /**
     * 学籍信息。
     *
     * 本接口必须是 POST，且要带上页面隐藏域里的 `xh_id` 与 `xh_id_code`（32 位散列），
     * 直接 GET 只会拿到页面骨架，拿不到学生数据。
     */
    suspend fun fetchStudentProfile(): ApiResult<StudentProfile> = withContext(Dispatchers.IO) {
        if (!sessionReady) return@withContext sessionError()
        val term = TermCalculator.autoTerm()
        val xqm = when (term.term) { 1 -> "3"; 2 -> "12"; else -> "3" }
        runCatching {
            val page = get(profileUrl)
            if (loginPage(page)) {
                sessionReady = false
                return@withContext ApiResult.Err("教务会话已失效，请重新登录")
            }
            val hidden = parseHidden(page)
            val body = post(
                profileUrl,
                FormBody.Builder()
                    .add("xh_id", hidden["xh_id"].orEmpty())
                    .add("fromXh_id", "")
                    .add("xh_id_code", hidden["xh_id_code"].orEmpty())
                    .add("xnm", term.xnm.toString())
                    .add("xqm", xqm)
                    .build(),
            )
            if (loginPage(body)) {
                sessionReady = false
                return@withContext ApiResult.Err("教务会话已失效，请重新登录")
            }
            val json = JSONObject(body)
            if (json.optString("xh").isBlank()) {
                return@withContext ApiResult.Err("没有读取到学籍信息，请稍后重试")
            }
            ApiResult.Ok(
                StudentProfile(
                    name = json.optString("xm"),
                    studentId = json.optString("xh"),
                    className = json.optString("bh_id"),
                    major = json.optString("zyh_id"),
                    college = json.optString("jg_id"),
                    status = json.optString("xjztdm"),
                    registerState = json.optString("bdzcbj"),
                    birthday = json.optString("csrq"),
                    nation = json.optString("mzm"),
                    idCard = json.optString("zjhm"),
                    phone = json.optString("sjhm"),
                    enrollDate = formatCompactDate(json.optString("rxrq")),
                    examNo = json.optString("ksh"),
                    examTicket = json.optString("zkzh"),
                    political = json.optString("zzmmm"),
                    education = json.optString("pyccdm"),
                    hometown = json.optString("syd"),
                )
            )
        }.getOrElse { ApiResult.Err(it.message ?: "读取学籍信息失败") }
    }

    /**
     * 空闲教室。
     *
     * 抓包实测：`zcd`（周次）和 `jcd`（节次）都是二进制位掩码，第 n 周 / 第 n 节对应 1 shl (n-1)。
     * 例：第 12 周 → 2048；第 4-5 节 → 8 + 16 = 24。星期用 `xqj` = 1..7。
     *
     * 名称与座位数走服务端：`cdmc` 模糊匹配场地名，`qszws` / `jszws` 是座位数下限 / 上限，
     * 三个参数原本就带着空值，抓包里都在，只是之前一律传空。空串 = 该项不限。
     * 场地类别只有 id（`cdlb_id`）没有名字，所以类别筛选由调用方拿返回的 `cdlbmc` 本地过滤。
     */
    suspend fun fetchFreeClassrooms(
        week: Int,
        weekday: Int,
        sections: Set<Int>,
        place: String = "",
        minSeats: Int? = null,
        maxSeats: Int? = null,
    ): ApiResult<ClassroomPage> {
        val first = fetchFreeClassroomsOnce(week, weekday, sections, place, minSeats, maxSeats)
        val keyword = place.trim()
        // `cdmc` 到底是模糊还是整名匹配没有实测依据（抓包里它一直是空值）。
        // 教务按整名匹配时，用户输「敏学」会被筛成空——那就在这里去掉名称再查一次，
        // 按场地名 / 楼栋本地模糊过滤兜住。只有服务端真的返回空才会多发这一枪。
        if (keyword.isBlank() || first !is ApiResult.Ok || first.value.rooms.isNotEmpty()) return first
        val again = fetchFreeClassroomsOnce(week, weekday, sections, "", minSeats, maxSeats)
        if (again !is ApiResult.Ok) return again
        val hit = matchRoomsByName(again.value.rooms, keyword)
        return ApiResult.Ok(again.value.copy(rooms = hit, total = hit.size))
    }

    private suspend fun fetchFreeClassroomsOnce(
        week: Int,
        weekday: Int,
        sections: Set<Int>,
        place: String,
        minSeats: Int?,
        maxSeats: Int?,
    ): ApiResult<ClassroomPage> = withContext(Dispatchers.IO) {
        if (!sessionReady) return@withContext sessionError()
        val term = TermCalculator.autoTerm()
        val xqm = when (term.term) { 1 -> "3"; 2 -> "12"; else -> "3" }
        // 节次是位掩码，任意组合都能表达（不要求连续）；空集合表示不限制，等同教务的「清空」
        val jcd = sections.filter { it in 1..maxSections }
            .fold(0) { acc, section -> acc or (1 shl (section - 1)) }
        val zcd = 1 shl (week.coerceIn(1, 30) - 1)
        runCatching {
            val body = post(
                baseUrl + "cdjy/cdjy_cxKxcdlb.html?doType=query&gnmkdm=N2155",
                FormBody.Builder()
                    .add("xqh_id", "1")
                    .add("xnm", term.xnm.toString())
                    .add("xqm", xqm)
                    .add("cdlb_id", "")
                    .add("cdejlb_id", "")
                    .add("qszws", minSeats?.toString() ?: "")
                    .add("jszws", maxSeats?.toString() ?: "")
                    .add("cdmc", place.trim())
                    .add("lh", "")
                    .add("jyfs", "0")
                    .add("cdjylx", "")
                    .add("sfbhkc", "")
                    .add("zcd", zcd.toString())
                    .add("xqj", weekday.coerceIn(1, 7).toString())
                    .add("jcd", jcd.toString())
                    .add("_search", "false")
                    .add("nd", System.currentTimeMillis().toString())
                    .add("queryModel.showCount", "1000")
                    .add("queryModel.currentPage", "1")
                    .add("queryModel.sortName", "cdbh ")
                    .add("queryModel.sortOrder", "asc")
                    .add("time", "0")
                    .build(),
            )
            if (loginPage(body)) {
                sessionReady = false
                return@withContext ApiResult.Err("教务会话已失效，请重新登录")
            }
            val json = JSONObject(body)
            val items = json.optJSONArray("items") ?: org.json.JSONArray()
            val rooms = (0 until items.length()).map { i ->
                val o = items.getJSONObject(i)
                Classroom(
                    name = o.optString("cdmc"),
                    code = o.optString("cdbh"),
                    building = o.optString("jxlmc"),
                    category = o.optString("cdlbmc"),
                    seats = o.optString("zws"),
                    campus = o.optString("xqmc"),
                )
            }
            // totalResult 才是教务认的总数；拿不到就退回本次取回条数
            ApiResult.Ok(
                ClassroomPage(
                    rooms = rooms,
                    total = json.optInt("totalResult", rooms.size).takeIf { it > 0 } ?: rooms.size,
                )
            )
        }.getOrElse { ApiResult.Err(it.message ?: "读取空闲教室失败") }
    }


    /**
     * 一门课的成绩构成：平时 / 期末 / 总评。
     *
     * 抓包实测（2026-11-29，`成绩明细查询更新.har`）：
     * `cjcx/cjcx_cxXsXmcjList.html?gnmkdm=N305007`，body 里除 xnm / xqm 外
     * 必须带 `jxb_id`（教学班 ID，每门课不同，取自课程列表接口的 `jxb_id`）。
     * 返回 `items[]` 每项含 `xmblmc`（考核环节，带权重）与 `xmcj`（该项成绩）。
     *
     * 注意：`cjcx_cxXsKcList.html` 只给总评 `zpcj`，拿不到平时/期末拆分，
     * 所以分项必须单独请求，按行展开时再拉。
     */
    suspend fun fetchCourseGradeItems(
        term: TermSpec,
        classId: String,
    ): ApiResult<List<CourseGradeItem>> = withContext(Dispatchers.IO) {
        if (!sessionReady) return@withContext sessionError()
        if (classId.isBlank()) return@withContext ApiResult.Err("缺少教学班编号，无法读取分项成绩")
        val xqm = when (term.term) { 1 -> "3"; 2 -> "12"; else -> "3" }
        runCatching {
            val body = post(
                baseUrl + "cjcx/cjcx_cxXsXmcjList.html?gnmkdm=N305007",
                FormBody.Builder()
                    .add("xnm", term.xnm.toString())
                    .add("xqm", xqm)
                    .add("jxb_id", classId)
                    .add("_search", "false")
                    .add("nd", System.currentTimeMillis().toString())
                    .add("queryModel.showCount", "50")
                    .add("queryModel.currentPage", "1")
                    // 抓包里是 `queryModel.sortName=+`，表单编码里 `+` 代表空格
                    .add("queryModel.sortName", " ")
                    .add("queryModel.sortOrder", "asc")
                    .add("time", "0")
                    .build(),
            )
            if (loginPage(body)) {
                sessionReady = false
                return@withContext ApiResult.Err("教务会话已失效，请重新登录")
            }
            val items = JSONObject(body).optJSONArray("items") ?: org.json.JSONArray()
            ApiResult.Ok(
                (0 until items.length()).map { i ->
                    val o = items.getJSONObject(i)
                    CourseGradeItem(
                        label = o.optString("xmblmc"),
                        score = o.optString("xmcj"),
                    )
                }.filter { it.label.isNotBlank() }
            )
        }.getOrElse { ApiResult.Err(it.message ?: "读取成绩构成失败") }
    }

    /**
     * 专业列表（级联第二级）。
     *
     * `jg_id` 就是学院下拉的 value，格式不统一：茶叶咖啡学院是 UUID，其余是两位数字。
     * 返回里 `zyh_id` 才是接口主键，`zyh` 只是四位短码，两个都留着——
     * 课表查询要 `zyh_id`，而班号只能推出 `zyh`，见 [MajorOption]。
     */
    suspend fun fetchMajors(collegeId: String, grade: String): ApiResult<List<MajorOption>> =
        withContext(Dispatchers.IO) {
            majorsCache["$collegeId|$grade"]?.let { return@withContext ApiResult.Ok(it) }
            runCatching {
                val url = baseUrl + "xtgl/comm_cxZydmList.html?jg_id=$collegeId&njdm_id=$grade" +
                    "&_=${System.currentTimeMillis()}&gnmkdm=N214505"
                val body = httpGetAuthed(url, classPageReferer)
                if (loginPage(body)) {
                    sessionReady = false
                    return@withContext ApiResult.Err("教务会话已失效，请重新登录")
                }
                val arr = JSONArray(body)
                val list = (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val id = o.optString("zyh_id").ifBlank { o.optString("zyh") }
                    val code = o.optString("zyh").ifBlank { id }
                    val name = o.optString("zymc")
                    if (id.isBlank() || name.isBlank()) null else MajorOption(id, name, code)
                }
                if (list.isNotEmpty()) majorsCache["$collegeId|$grade"] = list
                ApiResult.Ok(list)
            }.getOrElse { ApiResult.Err(it.message ?: "读取专业列表失败") }
        }

    /**
     * 某学院某年级下的全部班级，一次取回并缓存。
     *
     * 抓包已验证：只给 `jg_id + njdm_id` 就能拿到整张表（茶叶咖啡学院 25 级 12 个班），
     * 不必带 `zyh_id`。按专业过滤改在本地做，既不受服务端过滤语义影响，切专业也不用再发请求。
     */
    private suspend fun classRoster(collegeId: String, grade: String): List<RosterClass> {
        classRosterCache["$collegeId|$grade"]?.let { return it }
        val url = baseUrl + "xtgl/comm_cxBjdmList.html?jg_id=$collegeId&njdm_id=$grade" +
            "&_=${System.currentTimeMillis()}&gnmkdm=N214505"
        val body = httpGetAuthed(url, classPageReferer)
        if (loginPage(body)) {
            sessionReady = false
            throw IllegalStateException("教务会话已失效，请重新登录")
        }
        val arr = JSONArray(body)
        val list = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("bh_id").ifBlank { o.optString("bh") }
            val name = o.optString("bj")
            if (id.isBlank() || name.isBlank()) null
            else RosterClass(id, name, o.optString("zyh"), o.optString("zyh_id"))
        }
        if (list.isNotEmpty()) classRosterCache["$collegeId|$grade"] = list
        return list
    }

    /**
     * 班级列表（级联第三级）。
     *
     * 以前把 `zyh_id` 丢给服务端过滤，两个隐患：UUID 专业的过滤行为不可靠；
     * 过滤空掉时不报错，界面上就是「下拉框转完圈还是空的」。
     * 现在整表取回、本地按 `zyh` 短码过滤；过滤不到就退回全表，总比空下拉强。
     */
    suspend fun fetchClasses(
        collegeId: String,
        majorId: String,
        grade: String,
        majorCode: String = "",
    ): ApiResult<List<ClassOption>> = withContext(Dispatchers.IO) {
        runCatching {
            val roster = classRoster(collegeId, grade)
            val filtered = when {
                majorCode.isNotBlank() -> roster.filter { it.zyh == majorCode }
                majorId.isNotBlank() -> roster.filter { it.zyhId == majorId }
                else -> roster
            }
            val shown = filtered.ifEmpty { roster }
            ApiResult.Ok(shown.map { ClassOption(it.id, it.name) })
        }.getOrElse { ApiResult.Err(it.message ?: "读取班级列表失败") }
    }

    /**
     * 只有 8 位班号、没走级联时，反查这个班真正的 `zyh_id`。
     *
     * 班号前缀只是 `zyh` 短码，UUID 专业对不上。这里逐个学院拉该年级的班级全表按 `bh_id` 找回来。
     * 最多 12 个请求，而且只在前面的候选全部查空之后才会走，正常路径不会触发。
     */
    private suspend fun resolveZyhIdByClassCode(classId: String, grade: String, firstCollegeId: String): String {
        val ordered = ClassDirectory.colleges.sortedBy { if (it.id == firstCollegeId) 0 else 1 }
        for (college in ordered) {
            val hit = runCatching { classRoster(college.id, grade) }.getOrNull()
                ?.firstOrNull { it.id == classId }
            if (hit != null) return hit.zyhId
        }
        return ""
    }

    /**
     * 班级课表：一个班可能有课表1 / 课表2 / 课表3 多个方案。
     *
     * 接口用 `tjkbzxsdm` 区分方案（2026-12-02 抓包实测：三次预览只有这个字段不同，内容确实不一样）。
     * 方案名在详情响应里不返回，但规律是「班级名 + 课表N」，可以从 `jxbzc` 拼出来，
     * 所以不需要再走那个要学院 UUID 的列表接口。
     * 这里按 1..maxSchemes 逐个试，返回非空的方案；单个方案失败不拖垮整体。
     *
     * ⚠️ `zyh_id` 的坑（2026-12-03 修）：服务端拿 `bh_id + zyh_id` 一起匹配，
     * `zyh_id` 不对就**静默返回空 `kbList`**。而班号前四位只是 `zyh` 短码，
     * 咖啡科学与工程（`zyh=3210`，`zyh_id` 是 UUID）、智慧农业、各专升本专业全都对不上，
     * 陆羽班 `32022503` 连前缀都和实际专业（3208）不一致。
     * 所以这里按 [ClassCode.zyhCandidates] 逐候选试，拿到非空课表为止；
     * 候选全空、又是手输班号时，再反查一次真正的 `zyh_id` 重试。
     */
    suspend fun fetchClassTimetables(
        classId: String,
        term: TermSpec,
        majorId: String = "",
        grade: String = "",
        maxSchemes: Int = 3,
        majorCode: String = "",
        majorName: String = "",
        className: String = "",
        collegeId: String = "",
    ): ApiResult<List<ClassTimetable>> = withContext(Dispatchers.IO) {
        // 内存会话丢了还可以用本机保存的 Cookie 试一次，别一上来就把人挡回去。
        if (!sessionReady && sessionStore?.cookieHeader().isNullOrBlank()) {
            return@withContext sessionError()
        }
        val eightDigit = classId.length == 8 && classId.all { it.isDigit() }
        val njdm = when {
            eightDigit -> ClassCode.grade(classId)
            grade.isNotBlank() -> grade
            else -> return@withContext ApiResult.Err("这个班级没有班号规律，请先在级联里选好年级")
        }
        val savedCookie = if (sessionReady) "" else sessionStore?.cookieHeader().orEmpty()

        var hardError: String? = null

        suspend fun runSchemes(zyh: String): List<ClassTimetable> {
            val got = mutableListOf<ClassTimetable>()
            for (scheme in 1..maxSchemes.coerceIn(1, 5)) {
                try {
                    val one = fetchClassScheme(
                        classId, term, scheme, savedCookie, zyh, njdm,
                        majorName = majorName, className = className,
                    )
                    if (one.courses.isNotEmpty()) got += one
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val message = e.message ?: "班级课表查询失败"
                    // 会话类错误没必要换个候选再撞一遍。
                    if (message.contains("会话") || message.contains("请先")) {
                        hardError = message
                        return got
                    }
                    if (hardError == null) hardError = message
                }
            }
            return got
        }

        // 候选一：级联里选中的真实 zyh_id；候选二：班号前四位；候选三：从专业表反查到的 zyh_id。
        val resolved = if (!eightDigit) "" else {
            val prefix = ClassCode.major(classId)
            val preferKey = if (collegeId.isNotBlank()) "$collegeId|$njdm" else ""
            majorsCache[preferKey]?.firstOrNull { it.code == prefix }?.id
                ?: majorsCache.values.firstNotNullOfOrNull { list ->
                    list.firstOrNull { it.code == prefix }?.id
                }.orEmpty()
        }
        val candidates = ClassCode.zyhCandidates(classId, majorId, resolved)
        if (candidates.isEmpty()) {
            return@withContext ApiResult.Err("这个班级没有班号规律，请先在级联里选好专业和年级")
        }

        var found = emptyList<ClassTimetable>()
        for (zyh in candidates) {
            found = runSchemes(zyh)
            if (found.isNotEmpty() || hardError != null) break
        }

        // 全空且是手输班号：反查真正的 zyh_id 再试一轮（级联路径不会走到这里）。
        if (found.isEmpty() && hardError == null && eightDigit) {
            val scanned = resolveZyhIdByClassCode(classId, njdm, collegeId)
            if (scanned.isNotBlank() && scanned !in candidates) {
                found = runSchemes(scanned)
            }
        }

        hardError?.let { if (found.isEmpty()) return@withContext ApiResult.Err(it) }
        if (found.isEmpty()) {
            return@withContext ApiResult.Err(
                "没有查到该班级的课表。可能这个学期还没排课，或专业选错了——先在级联里重新选一遍专业再试。"
            )
        }
        ApiResult.Ok(found)
    }

    private fun fetchClassScheme(
        classId: String,
        term: TermSpec,
        scheme: Int,
        savedCookie: String,
        zyh: String,
        njdm: String,
        majorName: String = "",
        className: String = "",
    ): ClassTimetable {
        val xqm = when (term.term) { 1 -> "3"; 2 -> "12"; else -> "3" }
        val xqmmc = when (term.term) { 2 -> "2"; 3 -> "3"; else -> "1" }
        val form = FormBody.Builder()
            .add("xnm", term.xnm.toString())
            .add("xqm", xqm)
            .add("xnmc", "${term.xnm}-${term.xnm + 1}")
            .add("xqmmc", xqmmc)
            .add("xqh_id", "1")
            .add("njdm_id", njdm)
            .add("zyh_id", zyh)
            .add("bh_id", classId)
            .add("tjkbzdm", "1")
            .add("tjkbzxsdm", scheme.toString())
            .add("zymc", majorName)
            .add("jgmc", "")
            .add("njmc", njdm)
            .add("bj", className.ifBlank { classId })
            .add("xkrs", "")
            .add("jsxm", "")
            .add("lxdh", "")
            .add("bh", classId)
            .add("zs", "")
            .add("zxszjjs", "false")
            .add("akcxqjchb", "false")
            .add("xsdm", "")
            .add("kclxdm", "")
            .add("kclbdm", "")
            .add("kbsjlyqz", "")
            .add("yf", "")
            .add("kzlx", "ck")
            .add("sfcxxqh", "1")
            .build()
        val body = when {
            sessionReady -> post(baseUrl + "kbdy/bjkbdy_cxBjKb.html?gnmkdm=N214505", form)
            savedCookie.isNotBlank() ->
                postWithCookie(savedCookie, baseUrl + "kbdy/bjkbdy_cxBjKb.html?gnmkdm=N214505", form)
            else -> throw IllegalStateException("请先在“我的 → 校园服务账户 → 教务系统账户”登录教务系统")
        }
        if (loginPage(body)) {
            sessionReady = false
            throw IllegalStateException("教务会话已失效，请重新登录")
        }
        val json = JSONObject(body)
        // 复用学生课表的解析器：两边都是 kbList，字段名一致。
        val wrapped = JSONObject()
            .put("xnm", term.xnm)
            .put("xqm", xqm)
            .put("data", json.toString())
        val courses = WebScheduleParser.parse(wrapped)?.courses.orEmpty()
        val className = json.optJSONArray("kbList")?.let { arr ->
            (0 until arr.length())
                .mapNotNull { arr.optJSONObject(it)?.optString("jxbzc")?.takeIf(String::isNotBlank) }
                .firstOrNull()
        }.orEmpty()
        return ClassTimetable(classId, className, scheme, courses)
    }

    /** 20250901 → 2025-09-01，格式不认识就原样返回。 */
    private fun formatCompactDate(raw: String): String =
        if (raw.length == 8 && raw.all(Char::isDigit)) {
            "${raw.substring(0, 4)}-${raw.substring(4, 6)}-${raw.substring(6, 8)}"
        } else {
            raw
        }

    fun clearSession() {
        sessionReady = false
        cookieJar.clear()
    }

    private class MemoryCookieJar : CookieJar {
        private val store = ConcurrentHashMap<String, MutableList<Cookie>>()
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val bucket = store.getOrPut(url.host) { mutableListOf() }
            // 合并而不是覆盖：登录过程中 JSESSIONID 和 route 可能分两次下发。
            for (cookie in cookies) {
                bucket.removeAll { it.name == cookie.name && it.path == cookie.path }
                bucket += cookie
            }
        }
        override fun loadForRequest(url: HttpUrl): List<Cookie> = store[url.host].orEmpty()

        fun header(host: String): String = store[host].orEmpty().joinToString("; ") { "${it.name}=${it.value}" }

        fun clear() = store.clear()
    }
}

/**
 * 教务把多个值用 `<br/>` 直接拼在一个字段里（如 `明德楼208<br/>明德楼308`），
 * 原样显示会露出标签。统一转成中文顿号，顺带清掉其它残留标签与多余空白。
 */
internal fun cleanMultiValue(raw: String): String =
    raw.replace(Regex("(?i)<br\\s*/?>"), "、")
        .replace("&lt;br/&gt;", "、")
        .replace("&lt;br&gt;", "、")
        .replace(Regex("(?i)<[a-z/][^>]*>"), "")
        .replace(Regex("\\s*、\\s*"), "、")
        .replace(Regex("、{2,}"), "、")
        .replace(Regex("[\\s\\u3000]+"), " ")
        .trim()
        .trim('、')

/**
 * 从成绩页面地址推导数据接口，仅在已验证接口返回 404 时兜底。
 *
 * 页面地址形如 `…/cjcx/cjcx_cxDgXscj.html?gnmkdm=N305005`，
 * 去重后的 `doType` 会被去掉再加，缺少 `gnmkdm` 时补默认值，fragment 原样保留。
 */
internal fun deriveQueryUrl(pageUrl: String): String {
    val fragmentIndex = pageUrl.indexOf('#')
    val fragment = if (fragmentIndex >= 0) pageUrl.substring(fragmentIndex) else ""
    val withoutFragment = if (fragmentIndex >= 0) pageUrl.substring(0, fragmentIndex) else pageUrl
    val queryIndex = withoutFragment.indexOf('?')
    val base = if (queryIndex >= 0) withoutFragment.substring(0, queryIndex) else withoutFragment
    val parameters = if (queryIndex >= 0) {
        withoutFragment.substring(queryIndex + 1)
            .split('&')
            .filterNot { it.substringBefore('=').equals("doType", ignoreCase = true) }
            .toMutableList()
    } else {
        mutableListOf()
    }
    parameters += "doType=query"
    if (!parameters.any { it.startsWith("gnmkdm=") }) parameters += "gnmkdm=N305005"
    return "$base?${parameters.joinToString("&")}$fragment"
}

/**
 * 按场地名 / 楼栋做本地模糊匹配，给 `cdmc` 兜底用。
 *
 * 场地名形如「敏学楼215」，用户常常只记得楼名或房号，所以名称与楼栋都参与匹配；
 * 大小写不敏感（机房名里偶有字母编号）。
 */
internal fun matchRoomsByName(rooms: List<Classroom>, keyword: String): List<Classroom> {
    val k = keyword.trim()
    if (k.isBlank()) return rooms
    return rooms.filter {
        it.name.contains(k, ignoreCase = true) || it.building.contains(k, ignoreCase = true)
    }
}


