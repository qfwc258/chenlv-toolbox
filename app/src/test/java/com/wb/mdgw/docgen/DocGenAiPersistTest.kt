package com.wb.mdgw.docgen

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v5.2.0：AI 填表结果稳定保存的纯逻辑校验。
 *  - FieldDoc 的 AI 元数据（aiFilledKeys / aiFilledAt）序列化往返；
 *  - 旧数据（无这些字段）反序列化兼容、取默认值；
 *  - isAiFilled 判定；
 *  - 缓存快照字段序列化往返。
 */
class DocGenAiPersistTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `field doc ai metadata round trips`() {
        val doc = FieldDoc(
            lines = listOf(RuleLine.field("weitr", "张三"), RuleLine.field("leib", "民事")),
            aiFilledKeys = setOf("weitr"),
            aiFilledAt = 123456L
        )
        val restored = json.decodeFromString<FieldDoc>(json.encodeToString(doc))
        assertEquals(setOf("weitr"), restored.aiFilledKeys)
        assertEquals(123456L, restored.aiFilledAt)
        assertTrue(restored.isAiFilled("weitr"))
        assertFalse(restored.isAiFilled("leib"))
    }

    @Test
    fun `legacy field doc without ai metadata defaults empty`() {
        // 旧版持久化 JSON：只有 lines / updatedAt，无 aiFilledKeys / aiFilledAt
        val legacy = """{"lines":[{"type":"field","key":"weitr","value":"张三","text":"","alias":""}],"updatedAt":1}"""
        val doc = json.decodeFromString<FieldDoc>(legacy)
        assertTrue(doc.aiFilledKeys.isEmpty())
        assertEquals(0L, doc.aiFilledAt)
        assertFalse(doc.isAiFilled("weitr"))
    }

    @Test
    fun `ai fill cache snapshot round trips`() {
        val cache = DocGenAiFillCache(
            docTypeCode = "1",
            caseKey = "张三",
            mode = 0,
            instruction = "拆解",
            document = "起诉状全文",
            rawResult = "{\"values\":{\"weitr\":\"张三\"}}",
            overwrite = false,
            selectedKeys = setOf("weitr", "leib"),
            appliedValues = mapOf("weitr" to "张三", "leib" to "民事")
        )
        val restored = json.decodeFromString<DocGenAiFillCache>(json.encodeToString(cache))
        assertEquals(setOf("weitr", "leib"), restored.selectedKeys)
        assertEquals(mapOf("weitr" to "张三", "leib" to "民事"), restored.appliedValues)
        assertTrue(restored.hasResult)
        assertTrue(restored.hasDocument)
    }

    @Test
    fun `legacy ai fill cache without snapshot defaults empty`() {
        val legacy = """{"docTypeCode":"1","caseKey":"x","mode":0,"instruction":"","document":"","rawResult":"","overwrite":false,"updatedAt":1}"""
        val cache = json.decodeFromString<DocGenAiFillCache>(legacy)
        assertTrue(cache.selectedKeys.isEmpty())
        assertTrue(cache.appliedValues.isEmpty())
    }
}
