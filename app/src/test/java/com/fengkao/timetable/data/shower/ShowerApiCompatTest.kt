package com.fengkao.timetable.data.shower

import com.fengkao.timetable.data.shower.ble.BleSignBuilder
import com.fengkao.timetable.data.shower.ble.DeviceQueryState
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 趣智校园 2026-12 服务端升级回归：
 * 旧蓝牙三接口（rateOrder / upload data / upload fail）必须带 `phoneSystem=ios&version=6.5.34`，
 * 否则服务端返回「系统版本错误，请更新到最新版本」；其他接口仍保持 Android 原值。
 * 签名只由业务字段计算，不因平台/版本覆写而改变。
 */
class ShowerApiCompatTest {

    private val auth = ShowerAuth("LOGINCODE", "U100", "A200", "P300", "13800138000")
    private val device = ShowerDevice("SN001", "热水器", "C47F0EC99395", bluetoothOnly = true,
        deviceId = 3145, bigTypeId = 4, smallTypeId = 1)
    private val state = DeviceQueryState(protocolType = "20", randomNumber = "A1B2C3D4", state = 0, devType = 4, a1 = 1)

    private fun withServer(block: (MockWebServer, ShowerApi) -> Unit) {
        val server = MockWebServer()
        server.start()
        try {
            val api = ShowerApi(server.url("/").toString().trimEnd('/'), OkHttpClient())
            block(server, api)
        } finally {
            server.shutdown()
        }
    }

    private fun formOf(body: String): Map<String, String> =
        body.split('&').filter { '=' in it }.associate { part ->
            val k = part.substringBefore('=')
            val v = part.substringAfter('=')
            k to java.net.URLDecoder.decode(v, "UTF-8")
        }

    @Test
    fun compatFieldsOverrideOnlyPlatformAndVersion() {
        val base = auth.fields()
        assertEquals("android", base["phoneSystem"])
        assertEquals("6.5.31", base["version"])
        val overridden = bleCompatAuth(base)
        assertEquals("ios", overridden["phoneSystem"])
        assertEquals("6.5.34", overridden["version"])
        // 其余认证字段原样保留
        for (k in listOf("loginCode", "userId", "accountId", "projectId", "telephone", "telPhone")) {
            assertEquals(base[k], overridden[k])
        }
        // 原 map 不被修改
        assertEquals("android", base["phoneSystem"])
    }

    @Test
    fun bluetoothRateOrderSendsIosCompatParamsAndUnchangedSignature() = withServer { server, api ->
        server.enqueue(MockResponse().setBody(
            """{"success":true,"errorCode":0,"data":{"downData":"6000088000000000","consumeDate":"20261214230000","orderNo":"ORDER1"}}"""
        ))
        val rate = api.bleRate(auth, device, state)
        assertEquals("20261214230000", rate.consumeDate)
        assertEquals("ORDER1", rate.orderNo)
        assertEquals(8, rate.data.size)

        val req = server.takeRequest()
        assertEquals("/order/downRate/bluetooth/rateOrder", req.path)
        assertEquals("P300", req.getHeader("Config-Project"))
        val form = formOf(req.body.readUtf8())
        assertEquals("ios", form["phoneSystem"])
        assertEquals("6.5.34", form["version"])
        assertEquals("13800138000", form["telephone"])
        assertEquals("LOGINCODE", form["loginCode"])
        assertEquals("3145", form["deviceId"])
        // 签名仍然只用业务字段计算，和覆写前的算法完全一致
        val expected = BleSignBuilder.signRateOrder(auth.loginCode, auth.phone, "3145", "0", state.randomNumber)!!
        assertEquals(expected, form["signature"])
    }

    @Test
    fun bluetoothUploadSendsIosCompatParamsAndAccepts206WithoutData() = withServer { server, api ->
        server.enqueue(MockResponse().setBody(
            """{"success":false,"errorCode":206,"errorMessage":"已结算","data":null}"""
        ))
        val payload = ByteArray(42).apply { this[0] = 0x80.toByte() }
        val result = api.bleUpload(auth, state, payload)
        assertEquals("", result.clData)

        val req = server.takeRequest()
        assertEquals("/order/upload/bluetooth/data", req.path)
        val form = formOf(req.body.readUtf8())
        assertEquals("ios", form["phoneSystem"])
        assertEquals("6.5.34", form["version"])
        val xfData = form["xfData"]!!
        assertFalse(xfData.any { it in 'A'..'F' })
        val expected = BleSignBuilder.signUpload(auth.loginCode, auth.phone, xfData)!!
        assertEquals(expected, form["signature"])
    }

    @Test
    fun bluetoothFailSendsIosCompatParams() = withServer { server, api ->
        server.enqueue(MockResponse().setBody("""{"success":true,"errorCode":0,"data":null}"""))
        api.bleFail(auth, "20261214230000")
        val req = server.takeRequest()
        assertEquals("/order/upload/bluetooth/fail", req.path)
        val form = formOf(req.body.readUtf8())
        assertEquals("ios", form["phoneSystem"])
        assertEquals("6.5.34", form["version"])
        assertEquals("20261214230000", form["consumeDate"])
        assertEquals(BleSignBuilder.signFail(auth.loginCode, auth.phone, "20261214230000"), form["signature"])
    }

    @Test
    fun otherEndpointsKeepAndroidClientIdentity() = withServer { server, api ->
        server.enqueue(MockResponse().setBody("""{"success":true,"errorCode":0,"data":{}}"""))
        api.validate(auth)
        val req = server.takeRequest()
        assertEquals("/account/info", req.requestUrl!!.encodedPath)
        assertEquals("android", req.requestUrl!!.queryParameter("phoneSystem"))
        assertEquals("6.5.31", req.requestUrl!!.queryParameter("version"))
    }

    // ── 新版会话（登录响应带 v3LoginCode）：走 /order/bluetooth/app/... 正式通道 ──

    private val newAuth = ShowerAuth("V3SESSION", "U100", "A200", "P300", "13800138000", newBleApi = true)

    @Test
    fun newSessionPrefersV3LoginCodeFromLoginResponse() = withServer { server, api ->
        server.enqueue(MockResponse().setBody(
            """{"success":true,"data":{"loginCode":"old","v3LoginCode":"v3-session-key","userId":123,"userAccount":{"accountId":456,"projectId":789}}}"""
        ))
        val account = api.login(auth.phone, "123456", true)
        assertEquals("v3-session-key", account.loginCode)
        assertTrue(account.newBleApi)
        val body = formOf(server.takeRequest().body.readUtf8())
        assertEquals("6.5.31", body["version"])
        assertEquals("android", body["phoneSystem"])
        // 序列化往返后保持新版标记
        val restored = ShowerAuth.from(org.json.JSONObject(account.json().toString()))
        assertEquals(account, restored)
    }

    @Test
    fun legacyLoginWithoutV3StaysOnLegacyBleChannel() = withServer { server, api ->
        server.enqueue(MockResponse().setBody(
            """{"success":true,"data":{"loginCode":"old-session","userId":123,"userAccount":{"accountId":456,"projectId":789}}}"""
        ))
        val account = api.login(auth.phone, "123456", true)
        assertEquals("old-session", account.loginCode)
        assertEquals(false, account.newBleApi)
    }

    @Test
    fun newBleApiRateOrderUsesAppEndpointWithAndroidIdentity() = withServer { server, api ->
        server.enqueue(MockResponse().setBody(
            """{"success":true,"data":{"downData":"604e0d80210000112233445566778899","consumeDate":"20261227200000","orderNo":"ORDER2"}}"""
        ))
        api.bleRate(newAuth, device, state)
        val req = server.takeRequest()
        assertEquals("/order/bluetooth/app/downRate/rateOrder", req.path)
        val form = formOf(req.body.readUtf8())
        assertEquals("android", form["phoneSystem"])
        assertEquals("6.5.31", form["version"])
        assertEquals("V3SESSION", form["loginCode"])
        assertEquals(BleSignBuilder.signRateOrder(newAuth.loginCode, newAuth.phone, "3145", "0", state.randomNumber), form["signature"])
    }

    @Test
    fun newBleApiUploadSendsFullWireFrameTextLowercased() = withServer { server, api ->
        server.enqueue(MockResponse().setBody("""{"success":true,"errorCode":0,"data":{"clData":"abc"}}"""))
        val payload = ByteArray(42).apply { this[0] = 0x80.toByte(); this[1] = 0xAB.toByte(); this[2] = 0xCD.toByte() }
        val parsedState = DeviceQueryState("20", "A1B2C3D4", 3, 4, 1)
        val result = api.bleUpload(newAuth, parsedState, payload)
        assertEquals("abc", result.clData)
        val req = server.takeRequest()
        assertEquals("/order/bluetooth/app/upload/data", req.path)
        val form = formOf(req.body.readUtf8())
        val expected = com.fengkao.timetable.data.shower.ble.BleFrame.frameTextForPayload(
            com.fengkao.timetable.data.shower.ble.BleController.CMD_COLLECT, payload)
        assertTrue(expected.startsWith("#6000"))
        assertEquals(expected, form["xfData"])
        assertEquals("android", form["phoneSystem"])
        assertEquals("6.5.31", form["version"])
        assertEquals(BleSignBuilder.signUpload(newAuth.loginCode, newAuth.phone, expected), form["signature"])
    }

    @Test
    fun newBleApiUploadPrefersRawWireFrameText() = withServer { server, api ->
        server.enqueue(MockResponse().setBody("""{"success":true,"data":{"clData":"233630"}}"""))
        val rawUpper = "#60002D80FB00" + "80" + "00".repeat(41) + "AA16"
        val payload = ByteArray(48) { if (it == 0) 0x80.toByte() else 0x11 }
        api.bleUpload(newAuth, DeviceQueryState("", "A1B2", 3, 0, 1), payload, rawFrameText = rawUpper)
        val form = formOf(server.takeRequest().body.readUtf8())
        assertEquals(rawUpper.lowercase(), form["xfData"])
        assertEquals(BleSignBuilder.signUpload(newAuth.loginCode, newAuth.phone, rawUpper.lowercase()), form["signature"])
    }

    @Test
    fun newBleApiFailUsesMutiEndpoint() = withServer { server, api ->
        server.enqueue(MockResponse().setBody("""{"success":true,"data":null}"""))
        api.bleFail(newAuth, "20261227200000")
        val req = server.takeRequest()
        assertEquals("/order/bluetooth/muti/upload/fail", req.path)
        val form = formOf(req.body.readUtf8())
        assertEquals("android", form["phoneSystem"])
        assertEquals("6.5.31", form["version"])
        assertEquals("20261227200000", form["consumeDate"])
    }
}
