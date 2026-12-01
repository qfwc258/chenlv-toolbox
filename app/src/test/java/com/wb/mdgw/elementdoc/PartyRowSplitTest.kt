package com.wb.mdgw.elementdoc

import com.wb.mdgw.aifill.AiFillCore
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * 同类主体（多被执行人等）AI 填表拆分/复制单测。
 * 验证：repeatedRows 数组 → 一人一行；旧格式兜底拆解；幂等不叠加；解析兼容。
 */
class PartyRowSplitTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private fun corpus(): SpcCorpus {
        val f = listOf(
            File("app/src/main/assets/elementdoc/spc-2025-templates.json"),
            File("src/main/assets/elementdoc/spc-2025-templates.json")
        ).firstOrNull { it.isFile } ?: throw IllegalStateException("找不到要素式模板 JSON")
        return json.decodeFromString(f.readText(Charsets.UTF_8))
    }
    private fun template(): SpcTemplate = corpus().templates.first()
    private fun firstFieldRow(t: SpcTemplate): SpcRow =
        t.rows.first { it.kind in setOf("field", "guide", "full_input") }

    // ---------- AiFillCore 层：repeatedRows 解析 ----------

    @Test
    fun coreParse_repeatedRowsArray() {
        val raw = """{"values":{"row_a":"","row_b":"普通值"},"repeatedRows":{"row_a":["被执行人甲的完整行","被执行人乙的完整行"]}}"""
        val r = AiFillCore.parseResponse(raw)
        assertEquals(2, r.repeatedRows["row_a"]?.size)
        assertEquals("被执行人乙的完整行", r.repeatedRows["row_a"]?.get(1))
        assertEquals("普通值", r.values["row_b"])
        assertTrue(r.hasValues)
    }

    @Test
    fun coreParse_repeatedRowsSingleStringTolerated() {
        val raw = """{"repeatedRows":{"row_a":"单个主体行"}}"""
        val r = AiFillCore.parseResponse(raw)
        assertEquals(listOf("单个主体行"), r.repeatedRows["row_a"])
    }

    @Test
    fun coreParse_metaKeysNotFlattened() {
        val raw = """{"caseName":"案","repeatedRows":{"row_x":["甲","乙"]}}"""
        val r = AiFillCore.parseResponse(raw)
        // repeatedRows 不应被平坦化成 values 里的普通字段
        assertFalse(r.values.containsKey("repeatedRows"))
        assertEquals(2, r.repeatedRows["row_x"]?.size)
    }

    @Test
    fun systemPrompt_elementMentionsRepeatedRows() {
        val p = AiFillCore.systemPrompt(AiFillCore.MODE_EXTRACT, AiFillCore.Flavor.ELEMENT)
        assertTrue(p.contains("repeatedRows"))
        assertTrue(p.contains("严禁"))
    }

    // ---------- 兜底拆解 ----------

    @Test
    fun splitMergedPartyValue_splitsTwoParties() {
        val value = "被执行人一：贵州甲公司，住所地贵阳；被执行人二：湖南乙公司，住所地长沙"
        val parts = ElementAiFillEngine.splitMergedPartyValue(value, skeleton = "")
        assertNotNull(parts)
        assertEquals(2, parts!!.size)
        assertTrue(parts[0].contains("贵州甲公司"))
        assertTrue(parts[1].contains("湖南乙公司"))
        // 序号标记被替换为规范称谓
        assertTrue(parts[0].startsWith("被执行人："))
        assertTrue(parts[1].startsWith("被执行人："))
    }

    @Test
    fun splitMergedPartyValue_singlePartyReturnsNull() {
        val value = "被执行人一：贵州甲公司"
        assertNull(ElementAiFillEngine.splitMergedPartyValue(value, ""))
    }

    // ---------- merge：repeatedRows → 一人一行 ----------

    @Test
    fun merge_repeatedRows_createsOneExtraRowPerAdditionalParty() {
        val t = template()
        val row = firstFieldRow(t)
        val key = "${ElementAiFillEngine.ROW_PREFIX}${row.id}"
        val draft = ElementDraft(templateId = t.id)
        val result = ElementAiFillEngine.AiFillResult(
            repeatedRows = mapOf(key to listOf("主体甲完整行", "主体乙完整行", "主体丙完整行"))
        )
        val merged = ElementAiFillEngine.merge(t, draft, result)
        // 第 1 项回填原行，第 2/3 项各生成一行复制行
        assertTrue(merged.draft.rowValues[row.id]!!.contains("主体甲完整行") || merged.draft.rowValues[row.id]!!.isNotBlank())
        assertEquals(2, merged.draft.extraRows.size)
        assertEquals(2, merged.duplicatedRows)
        assertEquals("主体乙完整行", merged.draft.extraRows[0].value)
        assertEquals("主体丙完整行", merged.draft.extraRows[1].value)
        // 复制行唯一 uid、锚定原行
        assertEquals(row.id, merged.draft.extraRows[0].sourceRowId)
        assertEquals(2, merged.draft.extraRows.map { it.uid }.toSet().size)
    }

    @Test
    fun merge_mergedValueFallback_alsoSplitsIntoRows() {
        val t = template()
        val row = firstFieldRow(t)
        val key = "${ElementAiFillEngine.ROW_PREFIX}${row.id}"
        val draft = ElementDraft(templateId = t.id)
        // 模型没输出 repeatedRows，仍把两人塞进一个值（旧格式）
        val result = ElementAiFillEngine.AiFillResult(
            values = mapOf(key to "被执行人一：贵州甲公司；被执行人二：湖南乙公司")
        )
        val merged = ElementAiFillEngine.merge(t, draft, result)
        assertEquals(1, merged.draft.extraRows.size) // 第 2 个主体复制 1 行
        assertEquals(1, merged.duplicatedRows)
    }

    @Test
    fun merge_reapplyIsIdempotent_noDuplicateAccumulation() {
        val t = template()
        val row = firstFieldRow(t)
        val key = "${ElementAiFillEngine.ROW_PREFIX}${row.id}"
        val result = ElementAiFillEngine.AiFillResult(
            repeatedRows = mapOf(key to listOf("主体甲", "主体乙"))
        )
        val first = ElementAiFillEngine.merge(t, ElementDraft(templateId = t.id), result)
        assertEquals(1, first.draft.extraRows.size)
        // 第二次基于已填入的草稿重填（覆盖模式）
        val second = ElementAiFillEngine.merge(t, first.draft, result, overwriteExisting = true)
        assertEquals("重填不应叠加复制行", 1, second.draft.extraRows.size)
    }

    @Test
    fun merge_multiplePartyTypes_allSplitIntoRows() {
        val t = template()
        val rows = t.rows.filter { it.kind in setOf("field", "guide", "full_input") }.take(2)
        if (rows.size < 2) return
        val k1 = "${ElementAiFillEngine.ROW_PREFIX}${rows[0].id}"
        val k2 = "${ElementAiFillEngine.ROW_PREFIX}${rows[1].id}"
        val draft = ElementDraft(templateId = t.id)
        // 两个申请执行人行 + 两个被执行人行，同时命中
        val result = ElementAiFillEngine.AiFillResult(
            repeatedRows = mapOf(
                k1 to listOf("申请执行人甲", "申请执行人乙"),
                k2 to listOf("被执行人甲", "被执行人乙")
            )
        )
        val merged = ElementAiFillEngine.merge(t, draft, result)
        assertEquals(2, merged.duplicatedRows)
        assertEquals(2, merged.draft.extraRows.size)
        assertEquals(rows[0].id, merged.draft.extraRows[0].sourceRowId)
        assertEquals(rows[1].id, merged.draft.extraRows[1].sourceRowId)
    }

    @Test
    fun splitMergedPartyValue_supportsAppellantAndCreditor() {
        val appellant = "上诉人一：张三；上诉人二：李四"
        assertEquals(2, ElementAiFillEngine.splitMergedPartyValue(appellant, "")!!.size)
        val creditor = "债权人一：甲公司；债权人二：乙公司"
        assertEquals(2, ElementAiFillEngine.splitMergedPartyValue(creditor, "")!!.size)
    }

    @Test
    fun merge_keepsManualCopiedRows() {
        val t = template()
        val row = firstFieldRow(t)
        val key = "${ElementAiFillEngine.ROW_PREFIX}${row.id}"
        val manual = ElementDraft.ExtraRow(
            uid = "extra_${row.id}_12345_0", // 用户手动复制：无 _ai_ 标记
            sourceRowId = row.id, label = "被执行人2", value = "手动行"
        )
        val draft = ElementDraft(templateId = t.id, extraRows = listOf(manual))
        val result = ElementAiFillEngine.AiFillResult(
            repeatedRows = mapOf(key to listOf("主体甲", "主体乙"))
        )
        val merged = ElementAiFillEngine.merge(t, draft, result)
        // 手动行保留 + AI 复制 1 行
        assertEquals(2, merged.draft.extraRows.size)
        assertTrue(merged.draft.extraRows.any { it.uid == manual.uid })
    }
}
