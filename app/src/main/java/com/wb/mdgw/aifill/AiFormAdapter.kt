package com.wb.mdgw.aifill

/**
 * 外部模型 JSON 中识别出的目标表格类型。
 * @param code   目标类型 code
 * @param label  目标类型显示名（供提示）
 * @param reason 识别依据（模型指定 / 字段特征命中）
 */
data class AiTargetType(val code: String, val label: String, val reason: String)

/**
 * 「AI 填表」模块适配器：各表单页面实现本接口，即可复用统一的 [AiFillSheet] UI 与
 * [AiFillCore] 内核，无需复制粘贴浮层代码。
 *
 * 职责边界：
 *  - 浮层负责：模式切换、粘贴原文、快捷指令、流式调用、容错解析、逐条勾选、缓存；
 *  - Adapter 负责：把本模块模型映射成字段清单、把 AI 值写回本模块模型（含特有后处理）。
 *
 * 要素式文书的「官方骨架逐行回填 + □☑ 对齐」就放在 Adapter.apply 里
 * （调用 ElementAiFillEngine.merge / reflowToTemplate），不污染通用层。
 */
interface AiFormAdapter {
    /** 缓存隔离键，必须含类型/案名等维度，如 `element|<templateId>|<caseName>` */
    val scopeKey: String

    /** 浮层标题，如「AI 填表 · 证据目录」 */
    val title: String

    /** 提示词侧重：要素式文书要额外保官方骨架 */
    val flavor: AiFillCore.Flavor get() = AiFillCore.Flavor.GENERIC

    /** 当前可填字段（每次调用返回最新值，供浮层实时反映外部编辑） */
    fun fields(): List<AiFillCore.FillField>

    /**
     * 把 AI 结果写回本模块模型。
     * @return 实际写入的字段 key 集合（供浮层提示与缓存快照）
     */
    fun apply(
        result: AiFillCore.AiFillResult,
        selectedKeys: Set<String>,
        overwrite: Boolean
    ): Set<String>

    /**
     * 外部模型「解析并填入表格」时是否强制覆盖已填字段。
     * 证据目录这类动态列表返回 true——用户粘贴整份 JSON 的意图就是整体替换。
     * 默认 false 保持其它模块「不覆盖已填」的既有语义。
     */
    fun forceOverwriteOnExternal(): Boolean = false

    /** 该字段当前是否为空——用于判断缓存里的 AI 值是否被用户清空 */
    fun isFieldBlank(key: String): Boolean

    /** 恢复被清空的 AI 值（只填空的字段） */
    fun restore(values: Map<String, String>, keys: Set<String>)

    /**
     * apply 之后的一次性提示（如「已自动复制 2 个被执行人行」），默认空。
     * 浮层在每次 apply 后读取并展示，用于给用户操作反馈。
     */
    fun lastApplyNotice(): String = ""

    // ---------- 外部模型 JSON 自动联动表格类型（生成文书模块用） ----------

    /** 附加到外部提示词的模块要求（如类型清单 + docType 输出约定）；默认空，不影响其它模块 */
    fun extraPromptHint(): String = ""

    /** 当前表格类型 code；用于判断是否需要联动切换 */
    fun currentTypeCode(): String = ""

    /**
     * 从 AI 结果识别应填入的表格类型。返回 null = 无法识别或无需切换，沿用当前表格。
     * 默认 null，其它模块行为不变。
     */
    fun detectTargetType(result: AiFillCore.AiFillResult): AiTargetType? = null

    /**
     * 切换到目标表格类型，重建表单完成后回调 [onDone]，浮层随后把 JSON 值填入。
     * 默认直接回调（无类型概念的模块无需处理）。
     */
    fun requestTypeSwitch(code: String, onDone: () -> Unit) = onDone()
}
