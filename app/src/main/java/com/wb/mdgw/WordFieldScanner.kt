package com.wb.mdgw

/**
 * Word 待填字段识别与批量写回（纯逻辑，与 UI 解耦，可单测）。
 *
 * 打开 .docx 后，全文扫描「带下划线的填空」与「文本占位符」，按阅读顺序汇总，
 * 供集中填写面板一次填完；未被识别的位置仍可通过点击文字进入 [InPlaceEditDialog] 逐处补改。
 */

/** 字段来源类型 */
enum class WordFieldKind {
    /** Word 中带下划线样式的 run（含样式层继承的下划线） */
    UNDERLINE,
    /** 纯文本占位符，如 ____、【 】、（　）、{{字段}} */
    PLACEHOLDER
}

/** 扫描选项 */
data class FieldScanOptions(
    val includeUnderline: Boolean = true,
    val includePlaceholder: Boolean = true,
    /** 是否把整行装饰性下划线（无上下文文字的横线/分隔线）也列入待填字段 */
    val includeDecoration: Boolean = false
)

/**
 * 一个待填字段。
 * [id] 为稳定键，用于忽略列表与输入框状态；[target] + [groupIndex] 唯一定位到
 * `groupRuns(runsOf(target))[groupIndex]`，与就地编辑「按字段拆分」完全同源。
 */
data class WordField(
    val id: String,
    val target: EditTarget,
    val groupIndex: Int,
    val label: String,
    val value: String,
    val kind: WordFieldKind
)

object WordFieldScanner {

    // 全角空格 \u3000 需显式列出，Java 的 \s 默认不含它
    private val PLACEHOLDER_RE = Regex(
        """_{2,}|【[ \t\u3000]*】|（[ \t\u3000]{2,}）|\([ \t\u3000]{2,}\)|\{\{[^}]{1,40}\}\}|\[[ \t\u3000]{2,}\]"""
    )
    private val LINE_CHARS = setOf('_', '─', '—', '-', '=', '·', '.', '　', ' ')

    /**
     * 按文档阅读顺序扫描全文（段落 + 表格单元格）。
     *
     * @param doc 当前公文模型
     * @param options 识别规则开关
     * @param ignoredIds 用户已忽略的字段 id（仅影响结果列表，不修改文档）
     */
    fun scan(
        doc: GovDoc,
        options: FieldScanOptions = FieldScanOptions(),
        ignoredIds: Set<String> = emptySet()
    ): List<WordField> {
        val out = mutableListOf<WordField>()
        fun visit(target: EditTarget, runs: List<TextRun>, fallback: String) {
            if (runs.isEmpty()) return
            val groups = groupRuns(runs)
            groups.forEachIndexed { gi, g ->
                val id = fieldId(target, gi)
                if (id in ignoredIds) return@forEachIndexed
                val isUnderline = g.underline && options.includeUnderline
                val isPlaceholder = options.includePlaceholder && PLACEHOLDER_RE.containsMatchIn(g.text)
                if (!isUnderline && !isPlaceholder) return@forEachIndexed
                // 整行纯横线无论是下划线样式还是文本占位符，无上下文时都视为装饰线
                if (isDecorationLine(groups, gi) && !options.includeDecoration) return@forEachIndexed
                val kind = if (isUnderline) WordFieldKind.UNDERLINE else WordFieldKind.PLACEHOLDER
                out += WordField(
                    id = id,
                    target = target,
                    groupIndex = gi,
                    label = contextLabel(groups, gi, fallback),
                    value = g.text,
                    kind = kind
                )
            }
        }

        doc.blocks.forEachIndexed { idx, b ->
            when (b) {
                is Block.Para -> visit(EditTarget(idx), b.runs, "第 ${idx + 1} 段")
                is Block.Table -> b.rows.forEachIndexed { r, row ->
                    row.forEachIndexed { c, cell ->
                        visit(EditTarget(idx, r, c), cell, "表格 ${r + 1} 行 ${c + 1} 列")
                    }
                }
            }
        }
        return out
    }

    /** 字段稳定键：块 + 行列 + 样式组序号 */
    fun fieldId(target: EditTarget, groupIndex: Int): String =
        "${target.blockIndex}_${target.row}_${target.col}_$groupIndex"

    /**
     * 整行装饰性下划线判定：组内只含横线/下划线/空白（至少 3 个非空白符号），
     * 且同段其余所有组都没有实质文字（例如标题下的分隔线、签名线）。
     */
    private fun isDecorationLine(groups: List<RunGroup>, gi: Int): Boolean {
        val g = groups[gi]
        val marks = g.text.count { it in LINE_CHARS && !it.isWhitespace() }
        if (marks < 3 || g.text.any { it !in LINE_CHARS }) return false
        return groups.indices.all { i -> i == gi || groups[i].text.isBlank() }
    }

    /** 上下文标签：取字段前后的文字片段，便于在集中列表里辨认同文档多处相似字段 */
    private fun contextLabel(groups: List<RunGroup>, gi: Int, fallback: String): String {
        val before = normalize(groups.take(gi).joinToString("") { it.text })
        val after = normalize(groups.drop(gi + 1).joinToString("") { it.text })
        val prev = tail(before, 10)
        val next = head(after, 10)
        return when {
            prev.isNotEmpty() && next.isNotEmpty() -> "$prev … $next"
            prev.isNotEmpty() -> "$prev …"
            next.isNotEmpty() -> "… $next"
            else -> fallback
        }
    }

    private fun normalize(s: String): String =
        s.replace(Regex("""\s+"""), " ").trim()

    private fun head(s: String, max: Int): String =
        if (s.length <= max) s else s.take(max) + "…"

    private fun tail(s: String, max: Int): String =
        if (s.length <= max) s else "…" + s.takeLast(max)
}

/** 按 [EditTarget] 对文档做样式组级写回（字段集中面板与就地编辑共用的底层实现） */
object WordFieldEditor {

    /** 取段落 / 单元格的 run（纯逻辑版本） */
    fun runsOf(doc: GovDoc, target: EditTarget): List<TextRun> {
        val b = doc.blocks.getOrNull(target.blockIndex) ?: return emptyList()
        return when {
            b is Block.Para -> if (target.row < 0) b.runs else emptyList()
            b is Block.Table && target.row >= 0 -> b.rows.getOrNull(target.row)?.getOrNull(target.col) ?: emptyList()
            else -> emptyList()
        }
    }

    /**
     * 将一组样式组文本写回单个段落 / 单元格，保持各组原有的下划线、粗体、斜体样式。
     * 组内文本按各 run 原长度比例分配，与 [WordScreen.applyEditGroups] 行为一致。
     */
    fun applyGroups(doc: GovDoc, target: EditTarget, groupTexts: List<String>): GovDoc {
        val runs = runsOf(doc, target)
        val groups = groupRuns(runs)
        if (runs.isEmpty() || groupTexts.size != groups.size) return doc
        val newRunTexts = MutableList(runs.size) { "" }
        for ((gi, g) in groups.withIndex()) {
            val text = groupTexts[gi]
            val lens = g.runIndices.map { runs[it].text.length }
            val counts = proportionalSplit(lens, text.length)
            var cursor = 0
            for ((j, idx) in g.runIndices.withIndex()) {
                val end = (cursor + counts[j]).coerceAtMost(text.length)
                newRunTexts[idx] = text.substring(cursor, end)
                cursor = end
            }
            if (cursor < text.length) {
                val lastIdx = g.runIndices.last()
                newRunTexts[lastIdx] = newRunTexts[lastIdx] + text.substring(cursor)
            }
        }
        val blocks = doc.blocks.toMutableList()
        val newEdits = mutableSetOf<EditTarget>()
        when (val b = blocks.getOrNull(target.blockIndex)) {
            is Block.Para -> {
                val newRuns = b.runs.mapIndexed { k, r -> r.copy(text = newRunTexts[k]) }
                blocks[target.blockIndex] = Block.Para(newRuns, b.props)
                newRuns.indices.forEach { newEdits += EditTarget(target.blockIndex, runIndex = it) }
            }
            is Block.Table -> {
                if (target.row < 0) return doc
                val cell = b.rows.getOrNull(target.row)?.getOrNull(target.col) ?: return doc
                if (cell.size != newRunTexts.size) return doc
                val newCell = cell.mapIndexed { k, r -> r.copy(text = newRunTexts[k]) }
                val newRows = b.rows.mapIndexed { ri, row ->
                    if (ri != target.row) row else row.mapIndexed { ci, c -> if (ci != target.col) c else newCell }
                }
                blocks[target.blockIndex] = Block.Table(newRows)
                newCell.indices.forEach { newEdits += EditTarget(target.blockIndex, target.row, target.col, runIndex = it) }
            }
            else -> return doc
        }
        return doc.copy(blocks = blocks, edits = doc.edits + newEdits)
    }

    /**
     * 批量写回集中面板的字段值：按 [EditTarget] 聚合后一次提交。
     * 未改动或被忽略的组保持原文，返回新文档供调用方一次性 commitGov（单步撤销）。
     */
    fun applyFields(
        doc: GovDoc,
        values: Map<String, String>,
        options: FieldScanOptions = FieldScanOptions(),
        ignoredIds: Set<String> = emptySet()
    ): GovDoc {
        if (values.isEmpty()) return doc
        val fields = WordFieldScanner.scan(doc, options = options, ignoredIds = ignoredIds)
        val grouped = fields
            .filter { values.containsKey(it.id) && values[it.id] != it.value }
            .groupBy { it.target }
        var result = doc
        for ((target, list) in grouped) {
            val runs = runsOf(result, target)
            val groups = groupRuns(runs)
            if (groups.isEmpty()) continue
            // 目标在 result 中的 id 仍与初始扫描一致（同一位置、同样式分组数）
            val groupTexts = groups.map { it.text }.toMutableList()
            for (f in list) {
                if (f.groupIndex in groupTexts.indices) {
                    groupTexts[f.groupIndex] = values[f.id] ?: groupTexts[f.groupIndex]
                }
            }
            result = applyGroups(result, target, groupTexts)
        }
        return result
    }
}
