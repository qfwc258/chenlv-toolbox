package com.wb.mdgw.elementdoc

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.wb.mdgw.aifill.AiFillCore
import com.wb.mdgw.aifill.AiFillSheet
import com.wb.mdgw.aifill.AiFormAdapter

/**
 * 要素式文书「AI 填表」入口（薄适配层）。
 *
 * 全 App 的统一浮层在 [AiFillSheet]；本文件只负责把 SpcTemplate / ElementDraft 映射到
 * 通用字段、并把 AI 结果写回草稿（含官方骨架逐行回填 + □☑ 对齐）。
 * 保留函数签名是为了让 ElementFillScreen 零改动迁移，行为与旧版一致。
 */
@Composable
fun ElementAiFillSheet(
    template: SpcTemplate,
    draft: ElementDraft,
    onApply: (ElementDraft) -> Unit,
    onDismiss: () -> Unit
) {
    // rememberUpdatedState 保证 adapter 内读到的永远是最新草稿（apply 后界面立即刷新）
    val draftState = rememberUpdatedState(draft)
    val applyState = rememberUpdatedState(onApply)

    val adapter = remember(template.id) {
        object : AiFormAdapter {
            override val scopeKey: String get() = "element|${template.id}|${draftState.value.caseName}"
            override val title: String get() = "AI 填表 · ${template.displayName}"
            override val flavor: AiFillCore.Flavor get() = AiFillCore.Flavor.ELEMENT

            override fun fields(): List<AiFillCore.FillField> =
                ElementAiFillEngine.coreFields(template, draftState.value)

            var applyNotice = ""

            override fun apply(
                result: AiFillCore.AiFillResult,
                selectedKeys: Set<String>,
                overwrite: Boolean
            ): Set<String> {
                val filtered = result.copy(
                    values = result.values.filterKeys { it in selectedKeys },
                    // 多主体行跟随原行勾选：原行未勾选时不生成复制行
                    repeatedRows = result.repeatedRows.filterKeys { it in selectedKeys }
                )
                val merged = ElementAiFillEngine.merge(
                    template, draftState.value, ElementAiFillEngine.fromCore(filtered), overwrite
                )
                applyNotice = if (merged.duplicatedRows > 0) {
                    "已自动复制 ${merged.duplicatedRows} 个同类主体行，一人一行"
                } else ""
                applyState.value(merged.draft)
                return merged.appliedKeys.toSet()
            }

            override fun lastApplyNotice(): String = applyNotice

            override fun isFieldBlank(key: String): Boolean {
                val d = draftState.value
                return when {
                    key.startsWith(ElementAiFillEngine.ROW_PREFIX) ->
                        d.rowValues[key.removePrefix(ElementAiFillEngine.ROW_PREFIX)].isNullOrBlank()
                    key.startsWith(ElementAiFillEngine.GRID_PREFIX) -> {
                        val rest = key.removePrefix(ElementAiFillEngine.GRID_PREFIX)
                        val id = rest.substringBeforeLast("_")
                        val ci = rest.substringAfterLast("_").toIntOrNull() ?: -1
                        d.gridValues[id]?.getOrNull(ci).isNullOrBlank()
                    }
                    key.startsWith(ElementAiFillEngine.ATT_PREFIX) -> {
                        val p = key.removePrefix(ElementAiFillEngine.ATT_PREFIX).split("_")
                        if (p.size == 3) {
                            val ai = p[0].toIntOrNull() ?: -1
                            val ri = p[1].toIntOrNull() ?: -1
                            val ci = p[2].toIntOrNull() ?: -1
                            d.attachmentRows[ai]?.getOrNull(ri)?.getOrNull(ci).isNullOrBlank()
                        } else true
                    }
                    else -> true
                }
            }

            override fun restore(values: Map<String, String>, keys: Set<String>) {
                val d = draftState.value
                val rows = d.rowValues.toMutableMap()
                val grid = d.gridValues.toMutableMap()
                val att = d.attachmentRows.toMutableMap()
                keys.forEach { key ->
                    if (!isFieldBlank(key)) return@forEach
                    val v = values[key].orEmpty()
                    when {
                        key.startsWith(ElementAiFillEngine.ROW_PREFIX) ->
                            rows[key.removePrefix(ElementAiFillEngine.ROW_PREFIX)] = v
                        key.startsWith(ElementAiFillEngine.GRID_PREFIX) -> {
                            val rest = key.removePrefix(ElementAiFillEngine.GRID_PREFIX)
                            val id = rest.substringBeforeLast("_")
                            val ci = rest.substringAfterLast("_").toIntOrNull() ?: return@forEach
                            val cells = (grid[id] ?: template.rows.firstOrNull { it.id == id }?.cells ?: emptyList()).toMutableList()
                            while (cells.size <= ci) cells += ""
                            cells[ci] = v
                            grid[id] = cells
                        }
                        key.startsWith(ElementAiFillEngine.ATT_PREFIX) -> {
                            val p = key.removePrefix(ElementAiFillEngine.ATT_PREFIX).split("_")
                            if (p.size != 3) return@forEach
                            val ai = p[0].toIntOrNull() ?: return@forEach
                            val ri = p[1].toIntOrNull() ?: return@forEach
                            val ci = p[2].toIntOrNull() ?: return@forEach
                            val cur = att[ai] ?: template.attachments.getOrNull(ai)?.rows ?: return@forEach
                            val list = cur.map { it.toMutableList() }.toMutableList()
                            while (list.size <= ri) {
                                list += MutableList(template.attachments.getOrNull(ai)?.columns?.size?.coerceAtLeast(1) ?: 1) { "" }
                            }
                            while (list[ri].size <= ci) list[ri] += ""
                            list[ri][ci] = v
                            att[ai] = list.map { it.toList() }
                        }
                    }
                }
                applyState.value(d.copy(rowValues = rows, gridValues = grid, attachmentRows = att))
            }
        }
    }

    AiFillSheet(adapter = adapter, onDismiss = onDismiss)
}
