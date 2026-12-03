package com.fengkao.timetable.data.shower

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** 用水计时的格式化与开始时刻恢复。 */
class ShowerClockTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    @Test
    fun formatsMinutesAndSeconds() {
        assertEquals("00:00", ShowerClock.format(0))
        assertEquals("00:09", ShowerClock.format(9_800))
        assertEquals("12:34", ShowerClock.format(754_000))
    }

    @Test
    fun switchesToHourFormat() {
        assertEquals("1:00:00", ShowerClock.format(3_600_000))
        assertEquals("1:02:03", ShowerClock.format(3_723_000))
    }

    @Test
    fun clampsNegativeToZero() {
        // 手机时间被往回调时差值是负数，不能显示成负号。
        assertEquals("00:00", ShowerClock.format(-5_000))
    }

    @Test
    fun readsCompactConsumeDate() {
        val expected = LocalDateTime.of(2026, 9, 18, 15, 6, 55).atZone(zone).toInstant().toEpochMilli()
        assertEquals(expected, ShowerClock.fromConsumeDate("20260918150655", zone))
    }

    @Test
    fun returnsZeroForUnparsableDate() {
        assertEquals(0L, ShowerClock.fromConsumeDate("", zone))
        assertEquals(0L, ShowerClock.fromConsumeDate("null", zone))
        assertEquals(0L, ShowerClock.fromConsumeDate("昨天下午", zone))
    }

    @Test
    fun alsoReadsSpacedTimestamp() {
        // 同一个字段在别的接口里是带空格的格式，别处复用时要认。
        val expected = LocalDateTime.of(2026, 9, 18, 15, 6, 55).atZone(zone).toInstant().toEpochMilli()
        assertEquals(expected, ShowerClock.fromConsumeDate("2026-09-18 15:06:55", zone))
    }
}
