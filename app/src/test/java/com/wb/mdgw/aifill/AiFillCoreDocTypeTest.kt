package com.wb.mdgw.aifill

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiFillCoreDocTypeTest {

    @Test
    fun `解析字符串 docType`() {
        val raw = """{"docType":"8","values":{"weitr":"张三"},"missingChecklist":[],"summary":""}"""
        val r = AiFillCore.parseResponse(raw)
        assertEquals("8", r.docType)
        assertEquals("张三", r.values["weitr"])
    }

    @Test
    fun `解析数字 docType`() {
        val raw = """{"docType":8,"values":{"weitr":"张三"},"missingChecklist":[],"summary":""}"""
        val r = AiFillCore.parseResponse(raw)
        assertEquals("8", r.docType)
        assertEquals("张三", r.values["weitr"])
    }

    @Test
    fun `外部提示词包含模块附加要求`() {
        val prompt = AiFillCore.buildExternalPrompt(
            fields = listOf(AiFillCore.FillField("weitr", "委托人")),
            document = "",
            instruction = "拆解字段",
            includeDocument = false,
            extraHint = "【文书类型自动识别】docType 填 8"
        )
        assertTrue(prompt.contains("【文书类型自动识别】"))
        assertTrue(prompt.contains("docType 填 8"))
    }
}
