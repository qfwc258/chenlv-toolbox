package com.wb.mdgw.docgen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.wb.mdgw.aifill.AiFillCore
import com.wb.mdgw.aifill.AiFillSheet
import com.wb.mdgw.aifill.AiFormAdapter

/**
 * 生成文书模块「AI 填表」入口（薄适配层）。
 *
 * 全 App 统一浮层在 [AiFillSheet]；本文件只负责把 FieldDoc / List<RuleLine> 映射到通用
 * 字段、并把 AI 结果写回字段行（含 AI 角标元数据所需的 appliedKeys）。
 * 保留函数签名是为了让 DocGenScreen 零改动迁移。
 */
@Composable
fun DocGenAiFillSheet(
    docTypeCode: String,
    caseKey: String,
    doc: FieldDoc,
    /** 回传合并后的字段，以及本次由 AI 填入的 key（供主界面记录角标元数据） */
    onApply: (List<RuleLine>, Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val docState = rememberUpdatedState(doc)
    val applyState = rememberUpdatedState(onApply)

    val adapter = remember(docTypeCode, caseKey) {
        object : AiFormAdapter {
            override val scopeKey: String get() = "docgen|$docTypeCode|$caseKey"
            override val title: String get() = "AI 填表 · 生成文书"
            override val flavor: AiFillCore.Flavor get() = AiFillCore.Flavor.GENERIC

            override fun fields(): List<AiFillCore.FillField> = DocGenAiFillEngine.coreFields(docState.value)

            override fun apply(
                result: AiFillCore.AiFillResult,
                selectedKeys: Set<String>,
                overwrite: Boolean
            ): Set<String> {
                val filtered = result.copy(values = result.values.filterKeys { it in selectedKeys })
                val merged = DocGenAiFillEngine.merge(docState.value, DocGenAiFillEngine.fromCore(filtered), overwrite)
                applyState.value(merged.lines, merged.appliedKeys.toSet())
                return merged.appliedKeys.toSet()
            }

            /**
             * 外部模型粘贴整份 JSON 的意图是整体替换——强制覆盖已填字段。
             * 否则「解析并填入表格」会按默认「只填空」语义把已有值的字段全部跳过，
             * 表现为「已填入 0 项」（生成文书表单自带大量默认值，尤其明显）。
             * 与证据目录适配器行为对齐。
             */
            override fun forceOverwriteOnExternal(): Boolean = true

            override fun isFieldBlank(key: String): Boolean =
                docState.value.fieldLines().firstOrNull { it.key == key }?.value.isNullOrBlank()

            override fun restore(values: Map<String, String>, keys: Set<String>) {
                val restored = docState.value.lines.map { line ->
                    if (line.isField && line.key in keys && line.value.isBlank())
                        line.copy(value = values[line.key].orEmpty())
                    else line
                }
                applyState.value(restored, keys)
            }
        }
    }

    AiFillSheet(adapter = adapter, onDismiss = onDismiss)
}
