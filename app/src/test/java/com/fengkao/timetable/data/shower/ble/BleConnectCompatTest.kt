package com.fengkao.timetable.data.shower.ble

import com.fengkao.timetable.data.shower.ShowerAuth
import com.fengkao.timetable.data.shower.ShowerBleRate
import com.fengkao.timetable.data.shower.ShowerBleUpload
import com.fengkao.timetable.data.shower.ShowerDevice
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * linyu v3.2.4 蓝牙连接兼容回归：
 * - MAC 公开地址 ↔ 派生广播地址换算与同族校验；
 * - 候选地址顺序：已保存/扫描/台账/派生，去重且拒绝不同族地址；
 * - 重试策略：仅可重试失败换候选、首候选 8s 后续 10s、单候选 15s、NoService 不重试；
 * - 开阀时 CSR 芯片台账地址超时后自动回退派生广播地址，并把命中地址写进会话与保存回调。
 */
class BleConnectCompatTest {

    private val auth = ShowerAuth("loginCode", "u1", "a1", "p1", "13800138001")

    // ── MacFormat ──

    @Test
    fun convertsBetweenPublicAndDerivedStaticAddress() {
        assertEquals("00158304D300", MacFormat.publicAddressOf("C0:15:83:04:D3:00"))
        assertNull(MacFormat.publicAddressOf("00:15:83:04:D3:00"))
        assertEquals("C0158304D300", MacFormat.connectAddressFor("00158304D300"))
        assertEquals("C0158304D300", MacFormat.connectAddressFor("C0:15:83:04:D3:00"))
        // 首字节高位已置 1（80/40 等）时保持原值，不强行改写
        assertEquals("80158304D300", MacFormat.connectAddressFor("80158304D300"))
    }

    @Test
    fun normalizesAndRejectsInvalidMacs() {
        assertEquals("C0158304D300", MacFormat.normalize("c0-15-83-04-d3-00"))
        assertNull(MacFormat.normalize("not-a-mac"))
        assertNull(MacFormat.normalize("C0158304D30"))
    }

    @Test
    fun lookupVariantsKeepOriginalFirstAndAddPublicSibling() {
        assertEquals(listOf("C0:15:83:04:D3:00", "00158304d300"), MacFormat.lookupVariants("C0:15:83:04:D3:00"))
        assertEquals(listOf("00158304D300"), MacFormat.lookupVariants("00158304D300"))
    }

    @Test
    fun sameDeviceMacAcceptsOnlyPublicToDerivedStaticPair() {
        assertTrue(MacFormat.isSameDeviceMac("00:15:83:04:D3:00", "C0:15:83:04:D3:00"))
        assertTrue(MacFormat.isSameDeviceMac("C0158304D300", "c0:15:83:04:d3:00"))
        assertFalse(MacFormat.isSameDeviceMac("40:15:83:04:D3:00", "C0:15:83:04:D3:00"))
        assertFalse(MacFormat.isSameDeviceMac("00:15:83:04:D3:01", "C0:15:83:04:D3:00"))
        assertFalse(MacFormat.isSameDeviceMac("C4:7F:0E:C9:93:95", "00:15:83:04:D3:00"))
    }

    @Test
    fun candidatesFollowPriorityDedupeAndFamilyCheck() {
        val list = MacFormat.connectCandidates(
            ledgerMac = "00:15:83:04:D3:00",
            realMac = "C0:15:83:04:D3:00",
            scannedMac = "D0:15:83:04:D3:00", // 不同族，应被拒绝
            savedMac = "C0:15:83:04:D3:00",
            preferredMac = "00158304D300",
        )
        assertEquals(
            listOf(
                "00158304D300" to MacFormat.BleConnectSource.SAVED,
                "C0158304D300" to MacFormat.BleConnectSource.SAVED,
            ),
            list.map { it.mac to it.source },
        )
    }

    @Test
    fun candidatesForLedgerOnlyAddDerivedBroadcastFallback() {
        val list = MacFormat.connectCandidates(ledgerMac = "00:15:83:04:D3:00")
        assertEquals(
            listOf(
                "00158304D300" to MacFormat.BleConnectSource.LEDGER,
                "C0158304D300" to MacFormat.BleConnectSource.DERIVED,
            ),
            list.map { it.mac to it.source },
        )
        // 台账里已是广播地址时不重复追加派生地址
        val broadcast = MacFormat.connectCandidates(ledgerMac = "C4:7F:0E:C9:93:95")
        assertEquals(listOf("C47F0EC99395"), broadcast.map { it.mac })
    }

    // ── connectWithCandidates ──

    private fun controller(
        ble: ShowerBleTransport = object : ShowerBleTransport {
            override val isBluetoothOn = true
            override suspend fun connect(mac: String, timeoutMs: Long) = BleConnectResult.Ready
            override fun disconnect() {}
            override suspend fun query(timeoutMs: Long): DeviceQueryState? = null
            override suspend fun writeRate(downData: ByteArray) = true
            override suspend fun closeValve() = true
            override suspend fun collect(): BleCollectedData? = null
            override suspend fun writeBack(data: ByteArray) = true
        },
        fetchRate: suspend (ShowerAuth, ShowerDevice, DeviceQueryState) -> ShowerBleRate = { _, _, _ -> throw AssertionError("no rate") },
        uploadBill: suspend (ShowerAuth, DeviceQueryState, BleCollectedData) -> ShowerBleUpload = { _, _, _ -> throw AssertionError("no upload") },
        reportFail: suspend (ShowerAuth, String) -> Unit = { _, _ -> },
        savedMac: (String) -> String? = { null },
        scannedMac: (String) -> String? = { null },
        onConnectedMac: (String, String) -> Unit = { _, _ -> },
    ) = ShowerBleController(ble, fetchRate, uploadBill, reportFail, pauseMs = {}, savedMac = savedMac, scannedMac = scannedMac, onConnectedMac = onConnectedMac)

    @Test
    fun singleCandidateUses15sTimeout() = runBlocking {
        val timeouts = mutableListOf<Long>()
        val candidates = listOf(MacFormat.BleConnectCandidate("00:15:83:04:D3:00", MacFormat.BleConnectSource.LEDGER))
        val result = controller().connectWithCandidates(candidates, { _, t -> timeouts += t; BleConnectResult.Ready }, {})
        assertEquals(listOf(15_000L), timeouts)
        assertTrue(result is CandidateConnectResult.Ready)
        assertEquals("00:15:83:04:D3:00", (result as CandidateConnectResult.Ready).mac)
    }

    @Test
    fun retryableFailureFallsThroughToNextCandidateWithTieredTimeouts() = runBlocking {
        val calls = mutableListOf<Pair<String, Long>>()
        val gaps = mutableListOf<Long>()
        val candidates = MacFormat.connectCandidates(ledgerMac = "00:15:83:04:D3:00")
        val result = controller().connectWithCandidates(candidates, { c, t ->
            calls += c.mac to t
            if (c.mac.startsWith("00")) BleConnectResult.Failed("连接超时，请靠近设备后重试", retryableAddress = true)
            else BleConnectResult.Ready
        }, { gaps += it })
        assertEquals(listOf("00158304D300" to 8_000L, "C0158304D300" to 10_000L), calls)
        assertEquals(listOf(250L), gaps)
        assertEquals("C0158304D300", (result as CandidateConnectResult.Ready).mac)
        assertEquals(MacFormat.BleConnectSource.DERIVED, result.source)
    }

    @Test
    fun nonRetryableAndNoServiceStopImmediately() = runBlocking {
        val candidates = MacFormat.connectCandidates(ledgerMac = "00:15:83:04:D3:00")
        var attempts = 0
        val local = controller().connectWithCandidates(candidates, { _, _ -> attempts++; BleConnectResult.Failed("蓝牙未开启") }, {})
        assertEquals(1, attempts)
        assertTrue(local is CandidateConnectResult.Failed)
        attempts = 0
        val noSvc = controller().connectWithCandidates(candidates, { _, _ -> attempts++; BleConnectResult.NoService }, {})
        assertEquals(1, attempts)
        assertEquals(CandidateConnectResult.NoService, noSvc)
    }

    @Test
    fun allCandidatesFailingReturnsLastError() = runBlocking {
        val candidates = MacFormat.connectCandidates(ledgerMac = "00:15:83:04:D3:00")
        val result = controller().connectWithCandidates(candidates, { c, _ ->
            BleConnectResult.Failed(if (c.mac.startsWith("00")) "一次失败" else "二次失败", retryableAddress = true)
        }, {})
        assertEquals(CandidateConnectResult.Failed("二次失败"), result)
    }

    // ── 开阀时地址回退与命中记忆 ──

    @Test
    fun openFallsBackToDerivedBroadcastAddressAndSavesHitMac() = runBlocking {
        val events = mutableListOf<String>()
        val saved = mutableListOf<Pair<String, String>>()
        var preferredSeen: String? = null
        val transport = object : ShowerBleTransport {
            override val isBluetoothOn = true
            var connectedMac = ""
            var running = false
            override suspend fun connect(mac: String, timeoutMs: Long): BleConnectResult {
                events += "connect:$mac"
                return if (mac.startsWith("00")) BleConnectResult.Failed("连接超时，请靠近设备后重试", retryableAddress = true)
                else { connectedMac = mac; BleConnectResult.Ready }
            }
            override fun disconnect() { events += "disconnect" }
            override suspend fun query(timeoutMs: Long): DeviceQueryState? {
                events += "query"; return DeviceQueryState("20", "BBBB2222", if (running) 1 else 0, 0x20, 0x01)
            }
            override suspend fun writeRate(downData: ByteArray): Boolean { events += "writeRate"; return true }
            override suspend fun closeValve() = true
            override suspend fun collect(): BleCollectedData? = null
            override suspend fun writeBack(data: ByteArray) = true
        }
        val ble = controller(
            ble = transport,
            fetchRate = { _, _, _ -> ShowerBleRate(byteArrayOf(1), "20261231", "ORD-1") },
            savedMac = { sn -> saved.firstOrNull { it.first == sn }?.second },
            onConnectedMac = { sn, mac -> saved += sn to mac; events += "save:$sn=$mac" },
        )
        // 台账只有公开地址 00…，部分 CSR 芯片水表需要连派生的 C0… 广播地址
        val device = ShowerDevice("SN001", "热水器", "00:15:83:04:D3:00", bluetoothOnly = true, deviceId = 42, bigTypeId = 4, smallTypeId = 1)
        var prepared: BleSession? = null
        val result = ble.open(device, auth, previous = null) { prepared = it }
        assertTrue(result is BleOpenResult.Opened)
        val session = (result as BleOpenResult.Opened).session
        assertEquals("C0158304D300", session.mac)
        assertEquals(session, prepared)
        assertEquals(listOf("SN001" to "C0158304D300"), saved)
        assertEquals(
            listOf("connect:00158304D300", "connect:C0158304D300", "save:SN001=C0158304D300", "query", "writeRate"),
            events,
        )
        // 下次恢复会话时优先尝试记住的命中地址
        events.clear()
        transport.connectedMac = ""
        transport.running = true
        assertNull(preferredSeen)
        assertEquals(true, ble.confirmRunning(session, auth))
        assertEquals("connect:C0158304D300", events.first())
    }

    @Test
    fun scanAndSavedAddressesAreTriedBeforeLedger() = runBlocking {
        val tried = mutableListOf<String>()
        val ble = controller(
            ble = object : ShowerBleTransport {
                override val isBluetoothOn = true
                override suspend fun connect(mac: String, timeoutMs: Long): BleConnectResult { tried += mac; return BleConnectResult.Ready }
                override fun disconnect() {}
                override suspend fun query(timeoutMs: Long): DeviceQueryState? = DeviceQueryState("20", "BBBB2222", 0, 0x20, 0x01)
                override suspend fun writeRate(downData: ByteArray) = true
                override suspend fun closeValve() = true
                override suspend fun collect(): BleCollectedData? = null
                override suspend fun writeBack(data: ByteArray) = true
            },
            fetchRate = { _, _, _ -> ShowerBleRate(byteArrayOf(1), "20261231", "ORD-2") },
            savedMac = { "C0158304D300" },
            scannedMac = { "C0158304D300" },
        )
        val device = ShowerDevice("SN001", "热水器", "00:15:83:04:D3:00", bluetoothOnly = true, deviceId = 42, bigTypeId = 4, smallTypeId = 1)
        val result = ble.open(device, auth, null) {}
        assertTrue(result is BleOpenResult.Opened)
        assertEquals("C0158304D300", (result as BleOpenResult.Opened).session.mac)
        assertEquals(listOf("C0158304D300"), tried)
    }
}
