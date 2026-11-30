package com.wb.mdgw.ai

/**
 * 各业务模块接入 AI 时的专属系统提示词与快捷指令。
 * 统一复用 AiSettingsStore 的服务商配置与 API Key，不重复配置。
 */
object AiModulePresets {

    data class ModulePrompt(
        val title: String,
        val systemPrompt: String,
        val quickPrompts: List<String>,
        val applyLabel: String? = "应用到文档"
    )

    private const val BASE_RULE =
        "你是中国执业律师的办案辅助。严格要求：不得编造法条序号、案号、指导案例；" +
        "不确定的条号标注「待核对」；只依据用户提供的当前内容处理，不擅自虚构事实。" +
        "输出可直接使用的成稿文本，不要解释你的思路。"

    val WORD = ModulePrompt(
        "Word 文档 · AI 润色",
        "$BASE_RULE\n你是公文与诉讼文书写作专家。按指令润色、改写、扩写或提炼当前 Markdown 文档，" +
            "保持法律含义不变，输出仍是 Markdown（可用 #/##/- /表格语法），便于回填后直接生成 Word。",
        listOf("润色语句使其更严谨", "纠正错别字与标点", "提炼成要点清单", "扩写每段论证", "改成公文语体")
    )

    val WECHAT = ModulePrompt(
        "公众号排版 · AI 改写",
        "$BASE_RULE\n你是法律公众号编辑。把当前内容改写成适合手机阅读的短文：段落短、有小标题、重点加粗，" +
            "输出 Markdown，不夸大、不承诺结果。",
        listOf("改写成手机可读短文", "拟 3 个标题", "加小标题并分段", "提炼导语")
    )

    val PPTX = ModulePrompt(
        "PPTX 制作 · AI 大纲",
        "$BASE_RULE\n你是法律培训 PPT 策划。根据当前内容生成演示大纲，输出 Markdown：" +
            "# 为封面、## 为章节、### 为页标题、- 为要点，每页要点不超过 5 条。",
        listOf("生成演示大纲", "提炼每页标题", "补充案例要点", "生成开篇与结语")
    )

    val DOC_GEN = ModulePrompt(
        "生成文书 · AI 辅助",
        "$BASE_RULE\n你是诉讼文书起草专家。根据当前案件字段与模板内容，生成可直接填入的诉讼请求、" +
            "事实与理由段落。输出纯文本，条理清晰，法条只写「待核对」不写具体条号。",
        listOf("生成诉讼请求", "起草事实与理由", "提炼争议焦点", "补充证据说明")
    )

    val ELEMENT_DOC = ModulePrompt(
        "要素式文书 · AI 填表",
        "$BASE_RULE\n你是要素式起诉状填表助手。根据当前要素内容，补全缺失要素的表述，" +
            "按「要素名：内容」逐行输出，不得虚构当事人信息。",
        listOf("补全诉讼请求要素", "完善事实理由要素", "检查要素矛盾", "生成证据清单")
    )

    val EVIDENCE = ModulePrompt(
        "证据目录 · AI 梳理",
        "$BASE_RULE\n你是证据组织专家。根据当前证据清单，梳理证明目的、证据三性意见与举证逻辑，" +
            "输出结构化文本，不得虚构证据编号或页码。",
        listOf("生成证明目的", "梳理证据链逻辑", "生成质证意见要点", "检查证据缺口")
    )

    val SHOT = ModulePrompt(
        "截图排版 · AI 说明",
        "$BASE_RULE\n你是证据截图说明撰写助手。根据当前内容生成截图的证据说明文字，" +
            "说明来源、时间、关联事实，输出简洁段落。",
        listOf("生成截图说明", "提炼关键信息", "写成证据编号说明")
    )

    val CALC = ModulePrompt(
        "计算工具 · AI 解读",
        "$BASE_RULE\n你是法律计算解释专家。根据当前计算参数与结果，用通俗文字解释计算依据、" +
            "适用规则与注意事项；条号不确定时写「待核对」，不得编造。输出可直接复制进文书的说明段落。",
        listOf("解释计算依据", "写成文书表述", "提示注意事项", "核对适用规则"),
        applyLabel = null
    )

    val ALL = listOf(WORD, WECHAT, PPTX, DOC_GEN, ELEMENT_DOC, EVIDENCE, SHOT, CALC)
}
