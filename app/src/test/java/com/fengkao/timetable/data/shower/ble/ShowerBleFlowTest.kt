package com.fengkao.timetable.data.shower.ble

import com.fengkao.timetable.data.shower.ShowerAuth
import com.fengkao.timetable.data.shower.ShowerBleRate
import com.fengkao.timetable.data.shower.ShowerBleUpload
import com.fengkao.timetable.data.shower.ShowerDevice
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/** 蓝牙水表流程回归：旧水表记录一键结清后继续开阀、RAW 线上帧写回、已记账不误报失败。 */
class ShowerBleFlowTest {

    private val auth = ShowerAuth("loginCode", "u1", "a1", "p1", "13800138001")
    private val device = ShowerDevice(
        sn = "SN001", name = "宿舍热水器", mac = "AABBCCDDEEFF", bluetoothOnly = true,
        deviceId = 42, bigTypeId = 1, smallTypeId = 2, realMac = "AABBCCDDEEFF",
    )

    private fun encryptClData(plain: String): String {
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec("20210118klcx@002".toByteArray(Charsets.US_ASCII), "AES"))
        return java.util.Base64.getEncoder().encodeToString(cipher.doFinal(plain.toByteArray(Charsets.UTF_8)))
    }

    private class FakeTransport(
        private val queryStates: ArrayDeque<DeviceQueryState?>,
        private val closeResult: Boolean = true,
    ) : ShowerBleTransport {
        val events = mutableListOf<String>()
        var lastWriteBack: ByteArray? = null
        var writeBacks = 0
        override val isBluetoothOn: Boolean = true
        override suspend fun connect(mac: String, timeoutMs: Long): BleConnectResult {
            events += "connect:$mac"; return BleConnectResult.Ready
        }
        override fun disconnect() { events += "disconnect" }
        override suspend fun query(timeoutMs: Long): DeviceQueryState? {
            events += "query"; return queryStates.removeFirstOrNull()
        }
        override suspend fun writeRate(downData: ByteArray): Boolean { events += "writeRate"; return true }
        override suspend fun closeValve(): Boolean { events += "closeValve"; return closeResult }
        override suspend fun collect(): BleCollectedData {
            events += "collect"
            val payload = ByteArray(48) { if (it == 0) 0x80.toByte() else 0x11 }
            return BleCollectedData(payload, BleFrame.frameTextForPayload(BleController.CMD_COLLECT, payload))
        }
        override suspend fun writeBack(data: ByteArray): Boolean {
            events += "writeBack"; writeBacks++; lastWriteBack = data; return true
        }
    }

    @Test
    fun pendingSettlementClearsThenOpensInOneTap() = runBlocking {
        val transport = FakeTransport(ArrayDeque(listOf(
            DeviceQueryState("20", "AAAA1111", state = 3, devType = 0x20, a1 = 0x01),
            DeviceQueryState("20", "BBBB2222", state = 0, devType = 0x20, a1 = 0x01),
            DeviceQueryState("20", "CCCC3333", state = 0, devType = 0x20, a1 = 0x01),
        )))
        var rateRandom = ""
        var uploadedRaw: String? = null
        val controller = ShowerBleController(
            ble = transport,
            fetchRate = { _, _, st -> rateRandom = st.randomNumber; ShowerBleRate(byteArrayOf(1, 2), "20261227", "ORD-NEW") },
            uploadBill = { _, _, collected -> uploadedRaw = collected.rawFrameText; ShowerBleUpload(encryptClData("ok-01020304")) },
            reportFail = { _, _ -> },
            pauseMs = {},
        )
        var prepared: BleSession? = null
        val result = controller.open(device, auth, previous = null) { prepared = it }
        assertTrue(result is BleOpenResult.Opened)
        val opened = result as BleOpenResult.Opened
        assertTrue(opened.settledPrevious)
        assertEquals("ORD-NEW", opened.session.orderNo)
        assertEquals("CCCC3333", rateRandom)
        assertEquals(opened.session, prepared)
        assertTrue(uploadedRaw?.startsWith("#6000") == true)
        assertEquals(
            listOf("connect:AABBCCDDEEFF", "query", "collect", "writeBack", "query", "query", "writeRate"),
            transport.events,
        )
    }

    @Test
    fun idleMeterWithStalePreviousSessionOpensDirectly() = runBlocking {
        val transport = FakeTransport(ArrayDeque(listOf(
            DeviceQueryState("20", "DDDD4444", state = 0, devType = 0x20, a1 = 0x01),
        )))
        val controller = ShowerBleController(
            ble = transport,
            fetchRate = { _, _, _ -> ShowerBleRate(byteArrayOf(1), "20261227", "ORD-IDLE") },
            uploadBill = { _, _, _ -> throw AssertionError("idle meter must not upload bill") },
            reportFail = { _, _ -> },
            pauseMs = {},
        )
        val previous = BleSession("SN001", "AABBCCDDEEFF", "20261226", "ORD-OLD", auth.phone)
        val result = controller.open(device, auth, previous = previous) {}
        assertTrue(result is BleOpenResult.Opened)
        assertFalse((result as BleOpenResult.Opened).settledPrevious)
        assertEquals(listOf("connect:AABBCCDDEEFF", "query", "writeRate"), transport.events)
    }

    @Test
    fun settleAcceptsRawWireFrameClDataAndWritesBackExactWireBytes() = runBlocking {
        val wireBack = BleFrame.cmdToWire(BleController.CMD_WRITE_BACK_ALT, byteArrayOf(1, 2, 3))
        val wireClDataHex = BleFrame.toHex(wireBack).lowercase()
        val transport = FakeTransport(ArrayDeque(listOf(
            DeviceQueryState("20", "AAAA1111", state = 3, devType = 0x20, a1 = 0x01),
            DeviceQueryState("20", "BBBB2222", state = 0, devType = 0x20, a1 = 0x01),
            DeviceQueryState("20", "CCCC3333", state = 0, devType = 0x20, a1 = 0x01),
        )))
        val controller = ShowerBleController(
            ble = transport,
            fetchRate = { _, _, _ -> ShowerBleRate(byteArrayOf(1), "20261227", "ORD-WIRE") },
            uploadBill = { _, _, _ -> ShowerBleUpload(wireClDataHex) },
            reportFail = { _, _ -> },
            pauseMs = {},
        )
        val result = controller.open(device, auth, previous = null) {}
        assertTrue(result is BleOpenResult.Opened)
        assertArrayEquals(wireBack, transport.lastWriteBack)
    }

    @Test
    fun cleanupUnconfirmedAfterUploadNeverReportsOrderFailed() = runBlocking {
        val failReports = mutableListOf<String>()
        val transport = FakeTransport(ArrayDeque(listOf(
            DeviceQueryState("20", "AAAA1111", state = 1, devType = 0x20, a1 = 0x01), // before close
            DeviceQueryState("20", "BBBB2222", state = 3, devType = 0x20, a1 = 0x01), // after close: pending record
            DeviceQueryState("20", "CCCC3333", state = 3, devType = 0x20, a1 = 0x01), // cleanup readback #1
            DeviceQueryState("20", "DDDD4444", state = 3, devType = 0x20, a1 = 0x01), // cleanup readback #2
        )))
        val controller = ShowerBleController(
            ble = transport,
            fetchRate = { _, _, _ -> throw AssertionError("not opening") },
            uploadBill = { _, _, _ -> ShowerBleUpload(encryptClData("ok-01020304")) },
            reportFail = { _, consume -> failReports += consume },
            pauseMs = {},
        )
        val session = BleSession("SN001", "AABBCCDDEEFF", "20261227", "ORD-1", auth.phone)
        val result = controller.close(session, auth)
        assertTrue(result is BleInspection.Pending)
        assertTrue((result as BleInspection.Pending).message.contains("账单已结清"))
        assertEquals(2, transport.writeBacks)
        assertTrue("already-accounted bill must not be reported failed", failReports.isEmpty())
    }

    @Test
    fun uploadFailureIsReportedOnceAndKeepsRetryableSession() = runBlocking {
        val failReports = mutableListOf<String>()
        val transport = FakeTransport(ArrayDeque(listOf(
            DeviceQueryState("20", "AAAA1111", state = 1, devType = 0x20, a1 = 0x01),
            DeviceQueryState("20", "BBBB2222", state = 3, devType = 0x20, a1 = 0x01),
            DeviceQueryState("20", "CCCC3333", state = 3, devType = 0x20, a1 = 0x01),
        )))
        val controller = ShowerBleController(
            ble = transport,
            fetchRate = { _, _, _ -> throw AssertionError("not opening") },
            uploadBill = { _, _, _ -> throw java.io.IOException("上传失败") },
            reportFail = { _, consume -> failReports += consume },
            pauseMs = {},
        )
        val session = BleSession("SN001", "AABBCCDDEEFF", "20261227", "ORD-2", auth.phone)
        val result = controller.close(session, auth)
        assertTrue(result is BleInspection.Pending)
        assertTrue((result as BleInspection.Pending).message.contains("结算未完成"))
        assertEquals(listOf("20261227"), failReports)
    }
}
