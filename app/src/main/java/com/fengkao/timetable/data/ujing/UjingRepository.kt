package com.fengkao.timetable.data.ujing

import android.content.Context
import android.os.Build
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * u净洗衣仓库。
 *
 * 全部接口于 2026-11-28 用真实 token + 真实设备（恒园A栋-1楼 2 号滚筒机）实测通过：
 * 扫码换设备 → 查价目 → 建单 → 取支付宝支付链接 → 轮询订单状态 → 取消。
 *
 * 注意：建单之后**机器不会立刻启动**，必须完成支付；未支付的订单有约 3 分钟倒计时，
 * 超时自动释放设备。
 */

/** 普洱学院中心点，取自官方 App 缓存的定位。用它当锚点能拉到全部 92 家校内洗衣房。 */
private const val CAMPUS_LAT = 22.768007
private const val CAMPUS_LONT = 101.00055

class UjingRepository(context: Context) {

    private val store = UjingStore(context)
    private val gson = Gson()

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    fun isLoggedIn(): Boolean = store.token().isNotBlank()
    fun maskedToken(): String = store.maskedToken()
    fun phone(): String = store.phone()
    fun saveToken(token: String, phone: String = "") = store.saveToken(token, phone)
    fun logout() = store.clear()

    // ── 扫码 / 设备 ────────────────────────────────────────────────────

    /** 洗衣机二维码 → deviceId。二维码形如 `http://app.littleswan.com/u_download.html?type=Ujing&uuid=…&time=…`。 */
    suspend fun scanDeviceId(qrCode: String): String = withContext(Dispatchers.IO) {
        val data = call<UjingScanData>(
            "POST",
            "api/v1/devices/scanWasherCode",
            gson.toJson(mapOf("qrCode" to qrCode.trim())),
        )
        val result = data?.result
        val id = result?.deviceId.orEmpty()
        if (id.isBlank()) {
            throw UjingException(result?.status ?: -1, result?.reason?.ifBlank { null } ?: "这个码不能用来洗衣")
        }
        id
    }

    suspend fun device(deviceId: String): UjingDeviceDetail = withContext(Dispatchers.IO) {
        call<UjingDeviceDetail>("GET", "api/v1/devices/$deviceId", null)
            ?: throw IOException("没有读取到设备信息")
    }

    /**
     * 机型级价目 + 加购项。
     *
     * `devices/{id}` 不返回 `additionDevices`，加购只能从这里取；
     * 这里的 `basePrice` 单位是**分**（600 = 6 元），与 `devices/{id}` 的元不同。
     */
    suspend fun programInfo(deviceId: String): UjingProgramInfo = withContext(Dispatchers.IO) {
        call<UjingProgramInfo>(
            "GET",
            "api/v1/app/washer/devices/program/info?deviceId=$deviceId",
            null,
        ) ?: throw IOException("没有读取到价目信息")
    }

    // ── 附近洗衣房 ─────────────────────────────────────────────────────

    /**
     * 附近洗衣房的门店级空闲数。
     *
     * 只读接口，不涉及预约（普院也不支持预约：`devices/reserve` 直接返回
     * `1614 暂不支持预约`）。返回的是每家有几台可下单，不是逐台状态。
     *
     * 经纬度用校内固定锚点：校内各楼栋相距一两百米，服务端距离本来也只给到
     * 小数点后两位，为此申请定位权限不划算。出了学校这个排序会失真，但门店集合不变。
     */
    suspend fun nearbyStores(
        lat: Double = CAMPUS_LAT,
        lont: Double = CAMPUS_LONT,
    ): List<NearbyLaundry> = withContext(Dispatchers.IO) {
        val data = call<UjingStoreListData>(
            "GET",
            "api/v1/stores/near?lat=$lat&lont=$lont&page=1&size=100&scope=2000&mode=BA",
            null,
        )
        data?.storeList.orEmpty().toNearbyLaundries()
    }

    // ── 订单 ───────────────────────────────────────────────────────────

    /**
     * 建单。请求体 = 5 个必填字段 + 每个加购项一个平铺键。
     *
     * 加购的写法（反编译官方 2.4.18 的 `program.js` + 真实下单验证）：
     * `{"wp_detergentGearId":1,"wp_disinfectantGearId":4}`，值是选项 id，
     * **不是** `additionParams` 数组。服务端收到后记进 `wp_order.programs`，
     * 金额落在 `wp_order.totalPrice`（分），**不会**并进 `payPrice`
     * （`detergentPrice` 恒为 0，别拿它判断成败）。
     */
    suspend fun createOrder(
        detail: UjingDeviceDetail,
        model: UjingWashModel,
        liquids: Map<String, Int> = emptyMap(),
    ): UjingCreateOrderData =
        withContext(Dispatchers.IO) {
            val deviceId = detail.device?.deviceId.orEmpty()
            val storeId = detail.store?.storeId.orEmpty()
            if (deviceId.isBlank() || storeId.isBlank()) throw IOException("设备信息不完整，请重新扫码")
            val body = buildMap<String, Any> {
                put("type", detail.type)
                put("deviceTypeId", detail.device?.deviceTypeId ?: 0)
                put("deviceId", deviceId)
                put("deviceWashModelId", model.id)
                put("storeId", storeId)
                liquids.forEach { (key, optionId) -> put(key, optionId) }
            }
            call<UjingCreateOrderData>("POST", "api/v1/orders/create", gson.toJson(body))
                ?: throw IOException("下单失败")
        }

    suspend fun orderDetail(orderId: Long): UjingOrderDetail = withContext(Dispatchers.IO) {
        call<UjingOrderDetail>("GET", "api/v1/orders/$orderId/detail?additional=price", null)
            ?: throw IOException("没有读取到订单信息")
    }

    /** 进行中的订单；没有时接口返回一个字段全空的壳，这里当作 null。 */
    suspend fun lastRunningOrder(): UjingOrderDetail? = withContext(Dispatchers.IO) {
        val data = call<UjingOrderDetail>("GET", "api/v1/home/order/lastRunning", null)
        if (data == null || data.orderId == 0L) null else data
    }

    /** 取消未支付订单。该端点要求带一个 JSON body，空对象即可，否则会报 proto 解析错误。 */
    suspend fun cancelOrder(orderId: Long) = withContext(Dispatchers.IO) {
        call<Any>("POST", "api/v1/orders/$orderId/cancel", "{}")
        Unit
    }

    // ── 支付 ───────────────────────────────────────────────────────────

    /**
     * 取支付宝支付链接。返回的是 `alipays://platformapi/startapp?...` 深链，
     * 用 ACTION_VIEW 唤起支付宝即可，不需要集成支付宝 SDK。
     *
     * 注意一个订单只能锁定一个支付渠道，先调了支付宝，再调银联会返回「请勿重复请求」。
     */
    suspend fun alipayUrl(orderId: Long): String = withContext(Dispatchers.IO) {
        val query = buildString {
            append("channel=alipayF2F")
            append("&orderId=").append(orderId)
            append("&couponId=")
            append("&isUseRedPacket=false")
            append("&redPacketId=0")
            append("&alipayF2FNoAds=true")
            append("&branchType=0")
            append("&jumpToAliMini=true")
            append("&payVersion=1")
        }
        val data = call<UjingPayArgument>("GET", "api/v1/payment/arguments?$query", null)
        data?.url?.takeIf { it.isNotBlank() } ?: throw IOException("没有取到支付链接")
    }

    // ── 登录 ───────────────────────────────────────────────────────────

    /** 发短信验证码。这一步走「鉴权前」的 ZI 组请求头，没有 token。 */
    suspend fun sendCaptcha(mobile: String) = withContext(Dispatchers.IO) {
        val url = BASE_URL + "api/v1/captcha?mobile=" + mobile.trim() +
            "&sessionId=AFS_SWITCH_OFF&sig=AFS_SWITCH_OFF&token=AFS_SWITCH_OFF&type=1"
        val request = anonymousBuilder(url).get().build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException("发送验证码失败（HTTP ${response.code}）")
            val json = runCatching { JSONObject(text) }.getOrNull()
            val code = json?.optInt("code", 0) ?: 0
            if (code != 0 && code != 200) {
                throw UjingException(code, json?.optString("message").orEmpty().ifBlank { "发送验证码失败" })
            }
        }
        Unit
    }

    /** 手机号 + 验证码登录，成功后 token 落本地。首次登录服务端会自动注册。 */
    suspend fun login(mobile: String, captcha: String): String = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("mobile", mobile.trim())
            .put("captcha", captcha.trim())
            .toString()
        val request = anonymousBuilder(BASE_URL + "api/v1/login")
            .post(body.toRequestBody(JSON))
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            val json = runCatching { JSONObject(text) }.getOrNull()
                ?: throw IOException("登录返回异常，请稍后重试")
            val code = json.optInt("code", -1)
            if (code != 0 && code != 200) {
                throw UjingException(code, json.optString("message").ifBlank { "登录失败（$code）" })
            }
            val token = json.optJSONObject("data")?.optString("token").orEmpty()
            if (token.isBlank()) throw IOException("登录没有返回 token")
            store.saveToken(token, mobile.trim())
            token
        }
    }

    /**
     * 支付结果。`status == "3"` 为支付成功。
     * 服务端这个字段有时是数字有时是字符串，所以手写 JSON 解析，不用 Gson 强转。
     */
    suspend fun lastPayStatus(orderId: Long): Boolean = withContext(Dispatchers.IO) {
        val text = exec("GET", "api/v1/app/payment/$orderId/lastPayStatus", null)
        val data = runCatching { JSONObject(text).optJSONObject("data") }.getOrNull()
            ?: return@withContext false
        data.optString("status") == "3" || data.optInt("payFlag", 0) == 1
    }

    // ── 底层 ───────────────────────────────────────────────────────────

    private inline fun <reified T> call(method: String, path: String, body: String?): T? {
        val text = exec(method, path, body)
        val type = TypeToken.getParameterized(UjingResponse::class.java, T::class.java).type
        val response = gson.fromJson<UjingResponse<T>>(text, type)
            ?: throw IOException("u净服务没有返回内容")
        if (response.code != 0) {
            throw UjingException(response.code, response.message?.ifBlank { null } ?: "操作失败（${response.code}）")
        }
        return response.data
    }

    /** 鉴权前请求（发验证码 / 登录）用的请求头，与业务请求那组不同。 */
    private fun anonymousBuilder(url: String): Request.Builder = Request.Builder()
        .url(url)
        .header("x-app-code", "ZI")
        .header("x-app-version", "2.4.3")
        .header("User-Agent", "U jing/2.4.3 (iPhone; iOS 17.3; Scale/3.00)")
        .header("Content-Type", "application/json")

    private fun exec(method: String, path: String, body: String?): String {
        val token = store.token()
        if (token.isBlank()) throw UjingNotLoggedIn()
        val builder = Request.Builder()
            .url(BASE_URL + path)
            .header("Authorization", "Bearer $token")
            .header("Content-Type", "application/json")
            // 这几项是抓包里出现过的标识头，服务端不校验也照样带，避免被风控拦。
            .header("x-app-code", "BA")
            .header("x-app-version", "2.4.18")
            .header("x-mobile-brand", Build.BRAND.orEmpty().uppercase())
            .header("x-mobile-model", Build.MODEL.orEmpty())
        val requestBody = body?.toRequestBody(JSON)
        builder.method(method, requestBody)
        return client.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("u净服务返回 HTTP ${response.code}")
            }
            text
        }
    }

    private companion object {
        const val BASE_URL = "https://phoenix.ujing.online/"
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
