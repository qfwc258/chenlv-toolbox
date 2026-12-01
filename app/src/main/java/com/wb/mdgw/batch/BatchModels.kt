package com.wb.mdgw.batch

import kotlinx.serialization.Serializable

/**
 * 批量生成 · 案件批次模型。
 *
 * 设计要点：
 *  - 每个板块（证据目录 / 生成文书 / 要素式文书）各存一份 Batch，用 [kind] 区分。
 *  - [BatchCase.snapshot] 是板块特定的 JSON 字符串：由各板块把当前表单序列化后写入，
 *    生成时再反序列化回自己的草稿 DTO。Batch 层刻意不感知字段结构，保持通用与解耦。
 *  - 纯 JVM 数据类 + kotlinx.serialization，便于单测。
 */
@Serializable
data class BatchCase(
    val id: String,
    /** 案件名，用于列表显示与产物文件名（如 张三-合同纠纷） */
    val name: String,
    /** 板块特定表单快照（JSON 字符串） */
    val snapshot: String,
    /** 是否参与本次批量生成 */
    val enabled: Boolean = true
) {
    /** 显示用短名：空名回退为「未命名案件N」由调用方处理 */
    val displayName: String get() = name.ifBlank { "未命名案件" }
}

@Serializable
data class Batch(
    val kind: String = KIND_EVIDENCE,
    val cases: List<BatchCase> = emptyList(),
    val updatedAt: Long = 0L
) {
    val enabledCases: List<BatchCase> get() = cases.filter { it.enabled }

    companion object {
        const val KIND_EVIDENCE = "evidence"
        const val KIND_DOCGEN = "docgen"
        const val KIND_ELEMENT = "element"

        val ALL_KINDS = listOf(KIND_EVIDENCE, KIND_DOCGEN, KIND_ELEMENT)

        fun labelOf(kind: String): String = when (kind) {
            KIND_EVIDENCE -> "证据目录"
            KIND_DOCGEN -> "生成文书"
            KIND_ELEMENT -> "要素式文书"
            else -> kind
        }
    }
}
