package com.wb.mdgw.tableform

import com.wb.mdgw.aifill.AiFillCore
import org.junit.Assert.*
import org.junit.Test

class TableFormAiMappingTest {

    @Test
    fun `key builders are stable`() {
        assertEquals("para_3", TableFormAiMapping.paraKey(3))
        assertEquals("card_2_4", TableFormAiMapping.cardKey(2, 4))
        assertEquals("cell_5_6", TableFormAiMapping.cellKey(5, 6))
    }

    @Test
    fun `fields collect paragraphs and cards`() {
        val paras = mapOf(0 to "原告张三诉被告李四")
        val paraDocs = listOf(TfPara(0, "原告张三诉被告李四"), TfPara(2, ""))
        val cards = listOf(mapOf(1 to "借条", 2 to "1-2"))
        val fields = TableFormAiMapping.fields(
            paras, paraDocs, null, TfMode.CARD,
            listOf(1 to "证据名称", 2 to "页数"), cards, emptyMap()
        )
        assertEquals(4, fields.size)
        assertEquals("para_0", fields[0].key)
        assertEquals("card_0_1", fields[2].key)
        assertEquals("借条", fields[2].current)
        assertEquals("第1条 · 证据名称", fields[2].label)
    }

    @Test
    fun `apply writes paras cards cells`() {
        val applied = TableFormAiMapping.apply(
            mapOf("para_0" to "新正文", "card_1_1" to "新证据", "cell_3_4" to "新格"),
            paras = mapOf(0 to "旧正文"),
            cardRecords = listOf(mapOf(1 to "旧证据")),
            cellValues = mapOf(3 to 4 to "旧格")
        )
        assertEquals("新正文", applied.paras[0])
        assertEquals("新证据", applied.cardRecords[1][1])
        assertEquals("新格", applied.cellValues[3 to 4])
        assertEquals(setOf("para_0", "card_1_1", "cell_3_4"), applied.keys)
    }

    @Test
    fun `currentValue handles all three sources`() {
        val v = TableFormAiMapping.currentValue(
            "card_0_1", mapOf(), null, TfMode.CARD,
            listOf(mapOf(1 to "借条")), emptyMap()
        )
        assertEquals("借条", v)
        assertEquals("", TableFormAiMapping.currentValue("card_9_1", mapOf(), null, TfMode.CARD, emptyList(), emptyMap()))
    }
}
