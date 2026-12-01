package com.wb.mdgw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlobalSearchEngineTest {

    private val items = listOf(
        GlobalSearchItem("route", "便签", "功能入口", "NOTE", "功能"),
        GlobalSearchItem("route", "期间时效", "功能入口", "PERIOD", "功能"),
        GlobalSearchItem("template", "强制执行申请书", "申请 · 强制执行", "spc2025_075", "要素式文书"),
        GlobalSearchItem("note", "开庭提醒", "明天开庭", "n1", "便签 / 日程"),
        GlobalSearchItem("schedule", "上诉期满", "届满日备注", "s1", "便签 / 日程")
    )

    @Test
    fun matches_isCaseInsensitiveOnTitleAndSubtitle() {
        assertTrue(items[0].matches("便签"))
        assertTrue(items[2].matches("申请"))
        assertTrue(items[3].matches("开庭"))
        assertFalse(items[0].matches("不存在"))
        assertTrue(items[0].matches(""))
    }

    @Test
    fun sortedForDisplay_respectsSectionOrder() {
        val shuffled = listOf(items[4], items[2], items[1], items[3], items[0])
        val sorted = shuffled.sortedForDisplay("")
        assertEquals(listOf("功能", "功能", "要素式文书", "便签 / 日程", "便签 / 日程"), sorted.map { it.section })
    }

    @Test
    fun sortedForDisplay_titleHitBeforeSubtitleHit() {
        val list = listOf(
            GlobalSearchItem("template", "合同纠纷起诉状", "其他", "t1", "要素式文书"),
            GlobalSearchItem("template", "其他文书", "合同纠纷答辩状", "t2", "要素式文书")
        )
        val sorted = list.sortedForDisplay("合同纠纷")
        assertEquals("t1", sorted.first().target)
    }

    @Test
    fun sectionOrder_coversAllSections() {
        assertEquals(5, SECTION_ORDER.size)
        assertTrue(SECTION_ORDER.containsAll(listOf("功能", "要素式文书", "便签 / 日程", "最近文件", "法律查询")))
    }
}
