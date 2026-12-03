package com.fengkao.timetable.data.grades

import org.junit.Assert.assertEquals
import org.junit.Test

/** 教务字段里夹带 HTML 标签的清洗规则。 */
class CleanMultiValueTest {

    @Test
    fun turnsBrIntoChineseComma() {
        assertEquals("明德楼208、明德楼308", cleanMultiValue("明德楼208<br/>明德楼308"))
    }

    @Test
    fun handlesBrWithoutSlashAndWithSpaces() {
        assertEquals("敏学楼215、校园室外", cleanMultiValue("敏学楼215<br >校园室外"))
        assertEquals("A、B", cleanMultiValue("A<BR/>B"))
    }

    @Test
    fun handlesEscapedTag() {
        assertEquals("一号楼、二号楼", cleanMultiValue("一号楼&lt;br/&gt;二号楼"))
    }

    @Test
    fun keepsPlainValueUntouched() {
        assertEquals("敏学楼215", cleanMultiValue("敏学楼215"))
        assertEquals("", cleanMultiValue(""))
    }

    @Test
    fun collapsesRepeatedSeparatorsAndTrim() {
        assertEquals("A、B", cleanMultiValue("A<br/><br/>B"))
        assertEquals("A、B", cleanMultiValue(" A 、 B "))
    }

    @Test
    fun stripsOtherTags() {
        assertEquals("明德楼208", cleanMultiValue("<span>明德楼208</span>"))
    }
}
