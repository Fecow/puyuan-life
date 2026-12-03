package com.fengkao.timetable.data.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 班号解析：8 位数字，前 4 位是专业号，第 5-6 位是年级。 */
class ClassCodeTest {

    @Test
    fun extractsEightDigits() {
        assertEquals("32012501", ClassCode.parse("32012501"))
        assertEquals("32012501", ClassCode.parse("  32012501  "))
        assertEquals("32012501", ClassCode.parse("25级农学1班(本) 32012501"))
    }

    @Test
    fun rejectsInputWithoutEightDigits() {
        assertNull(ClassCode.parse("25级农学1班"))
        assertNull(ClassCode.parse("3201250"))
        assertNull(ClassCode.parse(""))
    }

    @Test
    fun derivesMajorAndGrade() {
        assertEquals("3201", ClassCode.major("32012501"))
        assertEquals("2025", ClassCode.grade("32012501"))
        assertEquals("3202", ClassCode.major("32022503"))
        assertEquals("2025", ClassCode.grade("32022503"))
    }

    @Test
    fun derivesGradeForOtherYears() {
        assertEquals("2024", ClassCode.grade("32012401"))
        assertEquals("2023", ClassCode.grade("32012302"))
    }

    /**
     * 咖啡科学与工程：`zyh = 3210`，`zyh_id` 是 UUID（2026-12-03 抓包）。
     * 级联里选中的 UUID 必须排在班号短码前面，否则第一发就是错的。
     */
    @Test
    fun zyhCandidatesPutCascadeMajorFirst() {
        val coffee = "3756D4CA167E4500E06317FC0EAC46BC"
        assertEquals(
            listOf(coffee, "3210"),
            ClassCode.zyhCandidates("32102501", coffee),
        )
    }

    @Test
    fun zyhCandidatesDedupeWhenCascadeEqualsPrefix() {
        assertEquals(listOf("3201"), ClassCode.zyhCandidates("32012501", "3201", "3201"))
        assertEquals(listOf("3201"), ClassCode.zyhCandidates("32012501", "3201"))
    }

    /** UUID 班号（留学生班之类）推不出前缀，只能用级联选中的专业。 */
    @Test
    fun zyhCandidatesSkipPrefixForNonNumericClassId() {
        val bh = "529A86938B547CABE053610110AC15AE"
        assertEquals(listOf(bh), ClassCode.zyhCandidates(bh, bh))
        assertEquals(emptyList<String>(), ClassCode.zyhCandidates(bh))
    }

    /** 手输班号时级联是空的，靠专业表反查到的 zyh_id 兜底。 */
    @Test
    fun zyhCandidatesIncludeResolvedIdLast() {
        assertEquals(listOf("3201", "9534"), ClassCode.zyhCandidates("32012501", "", "9534"))
    }
}
