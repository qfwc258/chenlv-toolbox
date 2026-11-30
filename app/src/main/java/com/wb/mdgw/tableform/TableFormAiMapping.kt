package com.wb.mdgw.tableform

import com.wb.mdgw.aifill.AiFillCore

/**
 * 通用表格表单的 AI 填表字段映射（纯 JVM 可单测）。
 *
 * 三种字段来源，统一用稳定 key：
 *  - 段落：`para_<domBodyIdx>`；
 *  - 卡片式：`card_<记录序号>_<逻辑列>`（如 `card_0_1`）；
 *  - 清单/网格式：`cell_<domRow>_<domCell>`。
 *
 * 表头文字作 label，让 AI 知道每个格子填什么。
 */
object TableFormAiMapping {

    fun paraKey(idx: Int) = "para_$idx"
    fun cardKey(record: Int, col: Int) = "card_${record}_$col"
    fun cellKey(row: Int, cell: Int) = "cell_${row}_$cell"

    /**
     * 收集字段。
     * @param paras 段落正文（domBodyIdx -> 当前值）
     * @param table 当前表格（可为 null）
     * @param mode 呈现模式
     * @param fields 表头列表（逻辑列 -> 标题）
     * @param cardRecords 卡片式记录
     * @param cellValues 清单/网格式单元格值
     */
    fun fields(
        paras: Map<Int, String>,
        paraDocs: List<TfPara>,
        table: TfTable?,
        mode: TfMode,
        fields: List<Pair<Int, String>>,
        cardRecords: List<Map<Int, String>>,
        cellValues: Map<Pair<Int, Int>, String>
    ): List<AiFillCore.FillField> = buildList {
        // 段落：以当前值为准（空则用原文作提示）
        paraDocs.forEach { p ->
            val current = paras[p.domBodyIdx] ?: p.text
            add(AiFillCore.FillField(paraKey(p.domBodyIdx), "正文段落 · ${p.text.take(12)}", current,
                p.text.take(200)))
        }
        when (mode) {
            TfMode.CARD -> {
                cardRecords.forEachIndexed { ri, rec ->
                    fields.forEach { (col, label) ->
                        add(AiFillCore.FillField(cardKey(ri, col), "第${ri + 1}条 · $label",
                            rec[col].orEmpty(), label))
                    }
                }
            }
            TfMode.LIST, TfMode.GRID -> {
                if (table != null) {
                    table.dataRows.forEach { row ->
                        row.cells.filter { !it.vMergeCont }.forEach { cell ->
                            val label = table.headerLabels()[cell.logicalCol] ?: "第${cell.logicalCol + 1}列"
                            add(AiFillCore.FillField(cellKey(cell.domRow, cell.domCell),
                                "第${cell.domRow + 1}行 · $label",
                                cellValues[cell.domRow to cell.domCell] ?: cell.text, label))
                        }
                    }
                }
            }
        }
    }

    /** 读取字段当前值 */
    fun currentValue(
        key: String,
        paras: Map<Int, String>,
        table: TfTable?,
        mode: TfMode,
        cardRecords: List<Map<Int, String>>,
        cellValues: Map<Pair<Int, Int>, String>
    ): String {
        val p = key.split("_")
        if (p.isEmpty()) return ""
        return when (p[0]) {
            "para" -> if (p.size != 2) "" else p[1].toIntOrNull()?.let { paras[it] }.orEmpty()
            "card" -> {
                if (p.size != 3) return ""
                val ri = p[1].toIntOrNull() ?: return ""
                val col = p[2].toIntOrNull() ?: return ""
                cardRecords.getOrNull(ri)?.get(col).orEmpty()
            }
            "cell" -> {
                if (p.size != 3) return ""
                val row = p[1].toIntOrNull() ?: return ""
                val cell = p[2].toIntOrNull() ?: return ""
                cellValues[row to cell].orEmpty()
            }
            else -> ""
        }
    }

    /** 应用结果：返回写回后的四份状态 */
    data class Applied(
        val paras: Map<Int, String>,
        val cardRecords: List<Map<Int, String>>,
        val cellValues: Map<Pair<Int, Int>, String>,
        val keys: Set<String>
    )

    fun apply(
        values: Map<String, String>,
        paras: Map<Int, String>,
        cardRecords: List<Map<Int, String>>,
        cellValues: Map<Pair<Int, Int>, String>
    ): Applied {
        val newParas = paras.toMutableMap()
        val newCards = cardRecords.map { it.toMutableMap() }.toMutableList()
        val newCells = cellValues.toMutableMap()
        val applied = mutableSetOf<String>()
        values.forEach { (key, value) ->
            val p = key.split("_")
            if (p.isEmpty()) return@forEach
            when (p[0]) {
                "para" -> {
                    if (p.size != 2) return@forEach
                    p[1].toIntOrNull()?.let { newParas[it] = value; applied += key }
                }
                "card" -> {
                    if (p.size != 3) return@forEach
                    val ri = p[1].toIntOrNull() ?: return@forEach
                    val col = p[2].toIntOrNull() ?: return@forEach
                    while (newCards.size <= ri) newCards += mutableMapOf()
                    newCards[ri][col] = value
                    applied += key
                }
                "cell" -> {
                    if (p.size != 3) return@forEach
                    val row = p[1].toIntOrNull() ?: return@forEach
                    val cell = p[2].toIntOrNull() ?: return@forEach
                    newCells[row to cell] = value
                    applied += key
                }
            }
        }
        return Applied(newParas, newCards.map { it.toMap() }, newCells, applied)
    }
}
