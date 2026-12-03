package com.fengkao.timetable.data.grades

import org.junit.Assert.assertEquals
import org.junit.Test

/** 成绩页面地址 → 数据接口的推导规则（仅在已验证接口 404 时使用）。 */
class DeriveQueryUrlTest {

    @Test
    fun appendsDoTypeQuery() {
        assertEquals(
            "https://jwxt.peu.edu.cn/jwglxt/cjcx/cjcx_cxDgXscj.html?gnmkdm=N305005&doType=query",
            deriveQueryUrl("https://jwxt.peu.edu.cn/jwglxt/cjcx/cjcx_cxDgXscj.html?gnmkdm=N305005"),
        )
    }

    @Test
    fun replacesExistingDoType() {
        assertEquals(
            "https://jwxt.peu.edu.cn/jwglxt/cjcx/cjcx_cxDgXscj.html?gnmkdm=N305005&doType=query",
            deriveQueryUrl("https://jwxt.peu.edu.cn/jwglxt/cjcx/cjcx_cxDgXscj.html?gnmkdm=N305005&doType=page"),
        )
    }

    @Test
    fun addsMissingGnmkdm() {
        assertEquals(
            "https://jwxt.peu.edu.cn/jwglxt/cjcx/cjcx_cxDgXscj.html?doType=query&gnmkdm=N305005",
            deriveQueryUrl("https://jwxt.peu.edu.cn/jwglxt/cjcx/cjcx_cxDgXscj.html"),
        )
    }

    @Test
    fun keepsFragment() {
        assertEquals(
            "https://jwxt.peu.edu.cn/jwglxt/cjcx/cjcx_cxDgXscj.html?gnmkdm=N305005&doType=query#top",
            deriveQueryUrl("https://jwxt.peu.edu.cn/jwglxt/cjcx/cjcx_cxDgXscj.html?gnmkdm=N305005#top"),
        )
    }

    @Test
    fun doesNotDuplicateDoType() {
        val once = deriveQueryUrl("https://jwxt.peu.edu.cn/jwglxt/cjcx/cjcx_cxDgXscj.html?gnmkdm=N305005")
        assertEquals(1, Regex("doType=").findAll(once).count())
    }
}
