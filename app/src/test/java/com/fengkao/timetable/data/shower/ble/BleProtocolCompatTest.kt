package com.fengkao.timetable.data.shower.ble

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 蓝牙水表协议兼容性回归测试（对齐上游 linyu v3.2.1）。
 *
 * 覆盖：
 * - 28 字节短状态帧解析（2026 年官方升级后的水表短载荷）；
 * - `0x22` 关阀应答 `0x81` 视为已关闭；
 * - 结算写回后的空闲回读确认（`BleSettlementCleanup`）。
 */
class BleProtocolCompatTest {

    private fun hex(s: String): ByteArray = BleFrame.fromHex(s)!!
    private fun wire(cmd: Int, data: ByteArray): String =
        String(BleFrame.cmdToWire(cmd, data), Charsets.US_ASCII)

    // ── 状态帧解析 ──

    @Test
    fun short28LayoutUsesOwnOffsets() {
        val pending = hex("800000020100000A0400004BB5C47F0E3E4CFD030000000001000000")
        val state = DeviceQueryParser.parse(pending)!!
        assertEquals(28, pending.size)
        assertEquals(3, state.state)
        // 短布局没有 protocolType 字段，不能拿 p[19] 冒充
        assertEquals("", state.protocolType)
        assertEquals("0000", state.randomNumber)
        assertEquals(0, state.devType)
        assertEquals(1, state.a1)
    }

    @Test
    fun short28IdleIsParsed() {
        val idle = hex("800000020100000A0400004BB5C47F0E3E4CFD000000000001000000")
        assertEquals(0, DeviceQueryParser.parse(idle)!!.state)
    }

    @Test
    fun long31LayoutUnchanged() {
        val payload = ByteArray(31).apply {
            this[0] = 0x80.toByte()
            this[19] = 0x20
            this[24] = 0xA1.toByte(); this[25] = 0xB2.toByte()
            this[26] = 0xC3.toByte(); this[27] = 0xD4.toByte()
            this[28] = 5
            this[29] = 0x04
            this[30] = 0x01
        }
        val state = DeviceQueryParser.parse(payload)!!
        assertEquals("20", state.protocolType)
        assertEquals("A1B2C3D4", state.randomNumber)
        assertEquals(5, state.state)
        assertEquals(4, state.devType)
        assertEquals(1, state.a1)
    }

    @Test
    fun unknownLengthsAndBadFirstByteRejected() {
        for (size in listOf(0, 20, 27, 29, 30)) {
            assertNull("size=$size", DeviceQueryParser.parse(ByteArray(size).apply { if (size > 0) this[0] = 0x80.toByte() }))
        }
        val bad = hex("800000020100000A0400004BB5C47F0E3E4CFD030000000001000000").copyOf().apply { this[0] = 0x81.toByte() }
        assertNull(DeviceQueryParser.parse(bad))
    }

    @Test
    fun threeNoPayloadCommandsCarryZeroByte() {
        assertEquals("#60000480230000A316\n", wire(0x23, DeviceQueryParser.requestData()))
        assertEquals("#60000480220000A216\n", wire(0x22, byteArrayOf(0)))
        assertEquals("#600004808500000516\n", wire(0x85, byteArrayOf(0)))
    }

    // ── 0x22 关阀应答 ──

    @Test
    fun closeValveAcceptsNormalAckAndAlreadyClosedAck() {
        assertTrue(BleController.valveCloseAccepted(byteArrayOf(0x80.toByte())))
        assertTrue(BleController.valveCloseAccepted(byteArrayOf(0x81.toByte(), 0x01)))
    }

    @Test
    fun closeValveRejectsEmptyOrOtherAck() {
        assertFalse(BleController.valveCloseAccepted(ByteArray(0)))
        assertFalse(BleController.valveCloseAccepted(byteArrayOf(0x00)))
        assertFalse(BleController.valveCloseAccepted(byteArrayOf(0x7F)))
    }

    // ── 结算写回清理确认 ──

    @Test
    fun writeAckAloneDoesNotProveIdle() = runBlocking {
        for (state in listOf(1, 3, 6, null)) {
            assertFalse(BleSettlementCleanup.confirm({}, { state }, retryDelay = {}))
        }
    }

    @Test
    fun readbackFollowsWriteAndProvesIdle() = runBlocking {
        val calls = mutableListOf<String>()
        assertTrue(BleSettlementCleanup.confirm({ calls += "write" }, { calls += "query"; 0 }, retryDelay = {}))
        assertEquals(listOf("write", "query"), calls)
    }

    @Test
    fun retriesWriteBackOnceWhenMeterStaysPending() = runBlocking {
        val states = ArrayDeque(listOf(3, 0))
        var writes = 0
        assertTrue(BleSettlementCleanup.confirm(writeBack = { writes++ }, readState = { states.removeFirst() }, maxAttempts = 2, retryDelay = {}))
        assertEquals(2, writes)
    }

    @Test
    fun returnsFalseWhenStillPendingAfterRetries() = runBlocking {
        var writes = 0
        assertFalse(BleSettlementCleanup.confirm(writeBack = { writes++ }, readState = { 3 }, maxAttempts = 2, retryDelay = {}))
        assertEquals(2, writes)
    }

    @Test
    fun lostWriteAckCanStillBeConfirmedIdle() = runBlocking {
        assertTrue(BleSettlementCleanup.confirm({ error("lost ack") }, { 0 }, retryDelay = {}))
    }

    @Test
    fun queryFailureRemainsUnconfirmed() = runBlocking {
        assertFalse(BleSettlementCleanup.confirm({}, { error("disconnected") }, retryDelay = {}))
    }

    @Test
    fun cancellationPropagatesAndNeverQueriesAnotherSession() = runBlocking {
        var queried = false
        try {
            BleSettlementCleanup.confirm({ throw CancellationException("cancelled") }, { queried = true; 0 }, retryDelay = {})
            fail("Cancellation must propagate")
        } catch (_: CancellationException) { }
        assertFalse(queried)
        try {
            BleSettlementCleanup.confirm({}, { throw CancellationException("cancelled") }, retryDelay = {})
            fail("Cancellation must propagate")
        } catch (_: CancellationException) { }
    }
}
