package com.wb.mdgw.batch

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class BatchImportTest {

    private val json = Json { encodeDefaults = true }

    @Test
    fun json_importsBatchCases() {
        val batch = Batch(
            kind = Batch.KIND_EVIDENCE,
            cases = listOf(
                BatchCase("1", "张三", "{\"title\":\"证据目录\"}"),
                BatchCase("2", "李四", "{}", enabled = false)
            )
        )
        val text = json.encodeToString(Batch.serializer(), batch)
        val parsed = BatchImport.parse(text.toByteArray(), "batch.json", Batch.KIND_EVIDENCE)
        assertNull(parsed.error)
        assertEquals(2, parsed.rows.size)
        assertEquals("张三", parsed.rows[0].name)
        assertEquals("{}", parsed.rows[1].snapshot)
    }

    @Test
    fun json_rejectsWrongKind() {
        val batch = Batch(kind = Batch.KIND_DOCGEN, cases = emptyList())
        val text = json.encodeToString(Batch.serializer(), batch)
        val parsed = BatchImport.parse(text.toByteArray(), "batch.json", Batch.KIND_EVIDENCE)
        assertNotNull(parsed.error)
        assertTrue(parsed.error!!.contains("类型不符"))
    }

    @Test
    fun json_importsRowArray() {
        val text = """[{"name":"王五","snapshot":"{\"a\":\"b\"}"}]"""
        val parsed = BatchImport.parse(text.toByteArray(), "rows.json", Batch.KIND_EVIDENCE)
        assertNull(parsed.error)
        assertEquals(1, parsed.rows.size)
        assertEquals("王五", parsed.rows[0].name)
    }

    @Test
    fun csv_importsSnapshotColumn() {
        val csv = "案件名,snapshot\n张三,\"{}\"\n李四,\"{}\"\n".toByteArray()
        val parsed = BatchImport.parse(csv, "cases.csv", Batch.KIND_EVIDENCE)
        assertNull(parsed.error)
        assertEquals(2, parsed.rows.size)
        assertEquals("张三", parsed.rows[0].name)
    }

    @Test
    fun csv_usesSnapshotMapper() {
        val csv = "案件名,名称1,页数1,证明目的1,来源1\n张三,合同,1-3,证明关系,原告\n".toByteArray()
        val parsed = BatchImport.parse(
            csv, "cases.csv", Batch.KIND_EVIDENCE,
            snapshotOf = { cols ->
                if (cols["名称1"].isNullOrBlank()) null
                else "{\"items\":[{\"name\":\"${cols["名称1"]}\"}]}"
            }
        )
        assertNull(parsed.error)
        assertEquals(1, parsed.rows.size)
        assertTrue(parsed.rows[0].snapshot.contains("合同"))
    }

    @Test
    fun csv_reportsEmpty() {
        val parsed = BatchImport.parse("案件名\n".toByteArray(), "cases.csv", Batch.KIND_EVIDENCE)
        assertNotNull(parsed.error)
    }

    @Test
    fun unsupportedExtensionReportsError() {
        val parsed = BatchImport.parse("x".toByteArray(), "a.pdf", Batch.KIND_EVIDENCE)
        assertNotNull(parsed.error)
        assertTrue(parsed.error!!.contains("不支持"))
    }

    @Test
    fun exportRoundTrips() {
        val batch = Batch(Batch.KIND_ELEMENT, listOf(BatchCase("1", "案A", "{\"x\":1}")))
        val text = BatchImport.export(batch)
        val parsed = BatchImport.parse(text.toByteArray(), "b.json", Batch.KIND_ELEMENT)
        assertNull(parsed.error)
        assertEquals("案A", parsed.rows[0].name)
    }
}
