package com.wb.mdgw.batch

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/** 把字段列拼成板块快照；返回 null 表示该行数据无效应跳过 */
typealias SnapshotOf = (Map<String, String>) -> String?

/**
 * 批量导入解析（纯 JVM，便于单测）：支持 JSON / CSV / XLSX。
 *
 * 统一两种数据形态：
 *  1. 「案件名 + snapshot(JSON)」两列 —— 通用，任何板块；
 *  2. 「案件名 + 若干字段列」—— 由 [snapshotOf] 回调把 Map<列名,值> 拼成板块特定 JSON。
 *
 * JSON 文件可直接是 [Batch] 的序列化结构（App 导出格式），也接受
 * `[{"name":...,"snapshot":...}]` 案件数组。
 */
object BatchImport {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    data class Row(val name: String, val snapshot: String)

    data class Parsed(
        val kind: String,
        val rows: List<Row>,
        val error: String? = null
    )

    /** 解析导入文件；[fileName] 仅用于判断扩展名 */
    fun parse(
        bytes: ByteArray,
        fileName: String,
        expectedKind: String,
        snapshotOf: SnapshotOf? = null
    ): Parsed {
        val lower = fileName.lowercase()
        return runCatching {
            when {
                lower.endsWith(".json") -> parseJson(bytes, expectedKind)
                lower.endsWith(".csv") -> parseCsv(bytes, expectedKind, snapshotOf)
                lower.endsWith(".xlsx") -> parseXlsx(bytes, expectedKind, snapshotOf)
                else -> Parsed(expectedKind, emptyList(), "不支持的格式：请选 .json / .csv / .xlsx")
            }
        }.getOrElse { Parsed(expectedKind, emptyList(), "解析失败：${it.message ?: "格式错误"}") }
    }

    private fun parseJson(bytes: ByteArray, expectedKind: String): Parsed {
        val text = bytes.toString(Charsets.UTF_8).trimStart('\uFEFF')
        // 形态一：完整 Batch
        runCatching {
            val batch = json.decodeFromString<Batch>(text)
            if (batch.kind != expectedKind) {
                return Parsed(expectedKind, emptyList(), "批次类型不符：文件为 ${Batch.labelOf(batch.kind)}，当前为 ${Batch.labelOf(expectedKind)}")
            }
            return Parsed(expectedKind, batch.cases.map { Row(it.name, it.snapshot) })
        }
        // 形态二：案件数组 [{name, snapshot}]
        val rows = json.decodeFromString<List<Row>>(text)
        return Parsed(expectedKind, rows)
    }

    /** CSV：首行表头，支持引号包裹与双引号转义 */
    private fun parseCsv(bytes: ByteArray, expectedKind: String, snapshotOf: SnapshotOf?): Parsed {
        val text = bytes.toString(Charsets.UTF_8).trimStart('\uFEFF')
        val records = parseCsvRows(text)
        if (records.isEmpty()) return Parsed(expectedKind, emptyList(), "CSV 为空")
        return rowsFromTable(records, expectedKind, snapshotOf)
    }

    private fun parseCsvRows(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val row = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuote = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                inQuote -> when {
                    c == '"' && i + 1 < text.length && text[i + 1] == '"' -> { cell.append('"'); i++ }
                    c == '"' -> inQuote = false
                    else -> cell.append(c)
                }
                c == '"' -> inQuote = true
                c == ',' -> { row += cell.toString(); cell.setLength(0) }
                c == '\n' -> { row += cell.toString().trimEnd('\r'); rows += row.toList(); row.clear(); cell.setLength(0) }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row += cell.toString().trimEnd('\r'); rows += row.toList() }
        return rows.filter { it.any { s -> s.isNotBlank() } }
    }

    /** XLSX：仅读第一个 sheet，用 Android/JVM 标准 ZIP + XML 解析（不引入 POI） */
    private fun parseXlsx(bytes: ByteArray, expectedKind: String, snapshotOf: SnapshotOf?): Parsed {
        val shared = mutableListOf<String>()
        var sheetXml: String? = null
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                when {
                    entry.name == "xl/sharedStrings.xml" -> shared += parseSharedStrings(zip.readBytes())
                    entry.name.startsWith("xl/worksheets/sheet") && entry.name.endsWith(".xml") && sheetXml == null ->
                        sheetXml = zip.readBytes().toString(Charsets.UTF_8)
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        val xml = sheetXml ?: return Parsed(expectedKind, emptyList(), "XLSX 中未找到工作表")
        val records = parseSheetXml(xml, shared)
        if (records.isEmpty()) return Parsed(expectedKind, emptyList(), "XLSX 无数据")
        return rowsFromTable(records, expectedKind, snapshotOf)
    }

    private fun parseSharedStrings(bytes: ByteArray): List<String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val root = doc.parse(ByteArrayInputStream(bytes)).documentElement
        val out = mutableListOf<String>()
        val nodes = root.getElementsByTagName("si")
        for (i in 0 until nodes.length) {
            val si = nodes.item(i)
            val texts = si.childNodes
            val sb = StringBuilder()
            for (j in 0 until texts.length) {
                val n = texts.item(j)
                if (n.nodeName == "t") sb.append(n.textContent)
            }
            out += sb.toString()
        }
        return out
    }

    /** 解析 sheet1.xml 的 <row>/<c>，处理 t="s"(共享字符串) 与内联字符串 */
    private fun parseSheetXml(xml: String, shared: List<String>): List<List<String>> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val root = doc.parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8))).documentElement
        val out = mutableListOf<List<String>>()
        val rowNodes = root.getElementsByTagName("row")
        for (r in 0 until rowNodes.length) {
            val rowNode = rowNodes.item(r)
            val cells = rowNode.childNodes
            val values = mutableListOf<String>()
            for (c in 0 until cells.length) {
                val cell = cells.item(c)
                if (cell.nodeName != "c") continue
                val type = cell.attributes?.getNamedItem("t")?.nodeValue
                val vNode = cell.childNodes.let { ns ->
                    (0 until ns.length).map { ns.item(it) }.firstOrNull { it.nodeName == "v" }
                }
                val value = vNode?.textContent.orEmpty()
                values += when (type) {
                    "s" -> value.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
                    "inlineStr" -> {
                        val isNode = cell.childNodes.let { ns ->
                            (0 until ns.length).map { ns.item(it) }.firstOrNull { it.nodeName == "is" }
                        }
                        isNode?.textContent.orEmpty()
                    }
                    else -> value
                }
            }
            out += values
        }
        return out.filter { it.any { s -> s.isNotBlank() } }
    }

    /** 表格 → 行：首行表头；若含 snapshot 列走两列模式，否则交给 snapshotOf */
    private fun rowsFromTable(
        records: List<List<String>>,
        expectedKind: String,
        snapshotOf: SnapshotOf?
    ): Parsed {
        val header = records.first().map { it.trim() }
        val nameIdx = header.indexOfFirst { it == "案件名" || it.lowercase() == "name" }
            .let { if (it >= 0) it else 0 }
        val snapIdx = header.indexOfFirst { it.lowercase() == "snapshot" }
        val rows = mutableListOf<Row>()
        for (r in 1 until records.size) {
            val cells = records[r]
            val name = cells.getOrNull(nameIdx).orEmpty().trim()
            if (name.isBlank()) continue
            val snapshot = if (snapIdx >= 0) {
                cells.getOrNull(snapIdx).orEmpty().trim()
            } else {
                val map = LinkedHashMap<String, String>()
                header.forEachIndexed { i, h -> if (i != nameIdx) map[h] = cells.getOrNull(i).orEmpty() }
                snapshotOf?.invoke(map)
            }
            if (!snapshot.isNullOrBlank()) rows += Row(name, snapshot)
        }
        if (rows.isEmpty()) return Parsed(expectedKind, emptyList(), "未解析到有效案件行（至少要「案件名」列）")
        return Parsed(expectedKind, rows)
    }

    /** 导出为 JSON（App 内备份 / 跨设备迁移） */
    fun export(batch: Batch): String = json.encodeToString(Batch.serializer(), batch)

    /**
     * 导出为 CSV（Excel 可编辑 / 跨设备迁移）。
     *
     * - 首列固定「案件名」，其余列由 [columnsOfSnapshot] 从每案快照展开；
     * - 列头取所有案件字段的**并集**，按首次出现顺序排列，缺失值留空；
     * - UTF-8 BOM 开头，Excel 直接打开不乱码；
     * - RFC4180 转义：含逗号 / 引号 / 换行的值用双引号包裹，内部引号翻倍；
     * - 纯 JVM，便于单测。
     */
    fun exportCsv(
        batch: Batch,
        columnsOfSnapshot: (String) -> Map<String, String>
    ): String {
        // 每案展开为有序列映射，首列案件名
        val maps = batch.cases.map { case ->
            val map = LinkedHashMap<String, String>()
            map["案件名"] = case.name
            runCatching { columnsOfSnapshot(case.snapshot) }
                .getOrDefault(emptyMap())
                .forEach { (k, v) -> if (k != "案件名") map[k] = v }
            map
        }
        // 列头并集，保持首次出现顺序
        val headers = LinkedHashSet<String>()
        headers += "案件名"
        maps.forEach { it.keys.forEach { k -> headers += k } }
        // 输出：BOM + 表头 + 数据行（CRLF）
        val sb = StringBuilder()
        sb.append('\uFEFF')
        sb.append(headers.joinToString(",") { csvCell(it) }).append("\r\n")
        maps.forEach { map ->
            sb.append(headers.joinToString(",") { h -> csvCell(map[h].orEmpty()) }).append("\r\n")
        }
        return sb.toString()
    }

    /** RFC4180 单元格转义 */
    private fun csvCell(value: String): String =
        if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else value
}
