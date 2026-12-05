package com.wb.mdgw.docgen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.wb.mdgw.aifill.AiFillCore
import com.wb.mdgw.aifill.AiFillSheet
import com.wb.mdgw.aifill.AiFormAdapter
import com.wb.mdgw.aifill.AiTargetType

/**
 * 生成文书模块「AI 填表」入口（薄适配层）。
 *
 * 全 App 统一浮层在 [AiFillSheet]；本文件只负责：
 *  - 把 FieldDoc / List<RuleLine> 映射到通用字段、把 AI 结果写回字段行（含 AI 角标元数据）；
 *  - 给外部模型提示词附「文书类型清单」，并解析 JSON 里的 docType / 字段特征，
 *    自动联动到对应表格类型后再填入（见 [DocGenTypeResolver]）。
 * 保留函数签名是为了让 DocGenScreen 零改动迁移。
 */
@Composable
fun DocGenAiFillSheet(
    docTypeCode: String,
    caseKey: String,
    doc: FieldDoc,
    /** 当前可选文书类型；用于外部模型 JSON 的表格类型自动联动 */
    typeList: List<DocTypeItem> = emptyList(),
    /** 切换到目标类型并重建表单后回调，浮层随后把 JSON 值填入目标表格 */
    onSwitchType: (code: String, onDone: () -> Unit) -> Unit = { _, done -> done() },
    /** 回传合并后的字段，以及本次由 AI 填入的 key（供主界面记录角标元数据） */
    onApply: (List<RuleLine>, Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val docState = rememberUpdatedState(doc)
    val applyState = rememberUpdatedState(onApply)
    val codeState = rememberUpdatedState(docTypeCode)

    // 可识别候选：只含绑定了字段结构的类型（内置 1/5/8/9）；2/3/4 等无专属结构不参与联动
    val candidates = remember(typeList) {
        val caseTypes = CaseTypeStore.load(context)
        typeList.mapNotNull { item ->
            val sid = item.caseTypeId.ifBlank { DocTypeStore.caseTypeIdFor(item.code) }
                .takeIf { it.isNotBlank() && caseTypes.any { c -> c.id == it } }
                ?: return@mapNotNull null
            DocGenTypeResolver.Candidate(
                code = item.code,
                label = item.label,
                caseTypeId = sid,
                keys = DefaultFields.keys(context, sid).toSet()
            )
        }
    }

    val adapter = remember(docTypeCode, caseKey, typeList) {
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

            // ---------- 外部模型 JSON → 自动联动表格类型 ----------

            override fun currentTypeCode(): String = codeState.value

            override fun extraPromptHint(): String {
                if (candidates.isEmpty()) return ""
                return buildString {
                    append("【文书类型自动识别】请先根据原文判断这份文书属于下面哪种表格类型，")
                    append("把该类型 code 以字符串形式写进 JSON 顶层 \"docType\" 字段，")
                    append("例如 {\"docType\":\"8\",\"values\":{...},\"missingChecklist\":[],\"summary\":\"\"}；")
                    append("无法确定时 docType 留空字符串，不要编造。候选类型：\n")
                    candidates.forEach { c ->
                        append("- code=${c.code} 名称=${c.label}：${typeFeature(c.caseTypeId)}\n")
                    }
                }
            }

            override fun detectTargetType(result: AiFillCore.AiFillResult): AiTargetType? {
                if (candidates.isEmpty()) return null
                val resolved = DocGenTypeResolver.resolve(
                    docType = result.docType,
                    jsonValues = result.values,
                    candidates = candidates,
                    currentCode = codeState.value
                )
                if (!resolved.shouldSwitch) return null
                val label = candidates.firstOrNull { it.code == resolved.code }?.label ?: resolved.code
                return AiTargetType(resolved.code, label, resolved.reason)
            }

            override fun requestTypeSwitch(code: String, onDone: () -> Unit) {
                onSwitchType(code, onDone)
            }
        }
    }

    AiFillSheet(adapter = adapter, onDismiss = onDismiss)
}

/** 给提示词看的类型特征，帮助模型在 JSON 顶层给出正确的 docType */
private fun typeFeature(caseTypeId: String): String = when (caseTypeId) {
    CaseTypeStore.ID_CRIMINAL_AID -> "刑事法律援助，案号含「援」，有侦查机关/罪名/强制措施/看守所，授权为刑事辩护"
    CaseTypeStore.ID_CIVIL_AID -> "民事法律援助，案号含「援」，有阅卷日期/阅卷内容，授权为一般授权"
    CaseTypeStore.ID_CRIMINAL_ENTRUST -> "刑事委托辩护合同，有合同编号/委托日期/风险告知，含侦查机关/罪名等刑事字段"
    CaseTypeStore.ID_CIVIL_ENTRUST -> "民事委托代理合同，有合同编号/委托日期/风险告知，案由为民事纠纷"
    else -> "按原文判断"
}
