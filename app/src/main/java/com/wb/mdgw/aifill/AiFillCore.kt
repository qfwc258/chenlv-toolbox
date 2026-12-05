package com.wb.mdgw.aifill

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 全 App 统一的「AI 按字段填表」纯 JVM 内核（零 Android 依赖，可单测）。
 *
 * 统一的东西：
 *  - 两种模式（指令补全 / 粘贴文书拆解）的系统提示词与防幻觉铁律；
 *  - 字段清单 JSON、用户消息模板、超长截断；
 *  - AI 响应容错解析（``` 包裹 / 平坦 map / 元字段缺失）；
 *  - 合并规则（只写非空值、key 必须存在、默认不覆盖已填）。
 *
 * 不改的东西（交给各模块 Adapter 自己处理）：
 *  - 字段怎么从本模块模型里取、值怎么写回本模块模型；
 *  - 要素式文书的「官方骨架逐行回填 + □☑ 对齐」——那是写回阶段的事，
 *    在 Adapter 的 apply 里调用 ElementAiFillEngine.reflowToTemplate 即可。
 */
object AiFillCore {

    const val MODE_EXTRACT = 0
    const val MODE_INSTRUCT = 1
    /** 外部大模型模式：导出提示词到剪贴板，用户粘到豆包等跑完再把 JSON 粘回来 */
    const val MODE_EXTERNAL = 2

    const val MAX_CONTEXT_CHARS = 24000
    const val MAX_DOCUMENT_CHARS = 30000
    /** 送给模型的原文上限：超长时按段落智能保留关键部分，不再粗暴截前 N 字 */
    const val MAX_DOCUMENT_SEND_CHARS = 12000
    /** 字段骨架 hint 的长度上限（原 600 太长，撑大 context 拖慢首字） */
    const val MAX_HINT_CHARS = 250

    /** 案名（草稿顶部「案名 / 当事人」框）在预览区的虚拟字段 key，不进 values */
    const val CASE_NAME_KEY = "__caseName"

    /** 模式决定了提示词的侧重：拆解强调「照抄原文、推断直接给规范值」，补全强调「不编造事实」 */
    enum class Flavor { GENERIC, ELEMENT }

    @Serializable
    data class AiFillResult(
        /** 模型识别出的文书类型 code（生成文书模块用；空 = 未识别/不适用） */
        val docType: String = "",
        val caseName: String = "",
        val signerName: String = "",
        val signDate: String = "",
        val values: Map<String, String> = emptyMap(),
        /**
         * 可重复主体行：key = 主体行 id（如 `row_被执行人法人`），value = 按原文顺序的
         * 每个主体完整行文本数组。第 1 项回填原行，第 2 项起由 Adapter 自动复制成 extraRows。
         * 仅要素式文书（Flavor.ELEMENT）使用，其它模块忽略。
         */
        val repeatedRows: Map<String, List<String>> = emptyMap(),
        val missingChecklist: List<String> = emptyList(),
        val summary: String = ""
    ) {
        val hasValues: Boolean get() = values.any { it.value.isNotBlank() } || repeatedRows.any { it.value.any { s -> s.isNotBlank() } }

        /** 有实质内容的字段 key（智能勾选用）：值为空的字段不勾，勾了也会被合并规则跳过 */
        val nonBlankKeys: Set<String> get() =
            values.filterValues { it.isNotBlank() }.keys +
                repeatedRows.filterValues { rows -> rows.any { it.isNotBlank() } }.keys
    }

    /** 统一字段描述。hint 可放官方原表骨架，供 AI 保格式回填。 */
    data class FillField(
        val key: String,
        val label: String,
        val current: String = "",
        val hint: String = ""
    )

    data class MergeOutcome(
        val values: Map<String, String>,
        val appliedKeys: List<String>,
        val skippedKeys: List<String>
    )

    val QUICK_PROMPTS = listOf(
        "补全所有空白字段的表述性内容",
        "润色诉讼请求使其更严谨",
        "完善事实与理由的逻辑",
        "生成证据说明"
    )

    val EXTRACT_PROMPTS = listOf(
        "从原文拆解并填入所有字段",
        "只提取当事人信息与案号",
        "只提取诉讼请求与事实理由",
        "只提取证据清单"
    )

    // ---------------- 系统提示词 ----------------

    fun systemPrompt(mode: Int, flavor: Flavor = Flavor.GENERIC): String = buildString {
        if (flavor == Flavor.ELEMENT) {
            append("你是中国执业律师的要素式文书填表助手。用户会给出最高法要素式文书的可填字段清单（JSON）。")
        } else {
            append("你是中国执业律师的文书填表助手。用户会给出一份表单的可填字段清单（JSON，含 key/中文标签/当前值）。")
        }
        append("请按同样的 key 返回填充后的 JSON，格式严格为：")
        append("{\"caseName\":\"\",\"signerName\":\"\",\"signDate\":\"\"," +
            "\"values\":{\"字段名\":\"填写内容\"},\"missingChecklist\":[\"缺口\"],\"summary\":\"一句话概述\"}\n")
        append("硬性要求：1) 只输出 JSON，不要任何解释、不要 markdown 代码块；")
        append("2) values 的 key 必须来自用户给的字段清单，不得改名；")
        append("带数字序号的动态列表字段（如 ev_0、ev_1）可按需递增序号扩展出 ev_10、ev_11 等新 key，")
        append("其余字段不得新增，且所有 key 都不得改名；")
        append("3) 不得编造当事人姓名、身份证号、住址、联系电话、案号、金额等事实信息——")
        append("这些字段若用户未提供就留空字符串；")
        append("4) 只补全「诉讼请求」「事实与理由」「代理意见」「证明目的」等表述性内容，措辞严谨、客观；")
        append("5) 法律依据不确定时该字段留空，不写具体条号、也不写任何占位字样；")
        if (mode == MODE_EXTRACT) {
            append("6) 以原文为准：原文明确写出的字段（即使 current 非空也要按原文重新填写），" +
                "不要因为 current 有值就留空或沿用旧值；原文完全未提及的字段才保留 current 原样；")
        } else {
            append("6) 用户已填内容（current 非空）保持原样，不要改写；")
        }
        append("7) 材料未提供的重要缺口写入 missingChecklist 数组提醒律师补填；")
        append("8) 若字段清单中出现 dlrdh（法定代理人电话·受援人），该字段专指受援人本人的法定代理人的联系电话，")
        append("不是法律援助律师、承办律师或指派律师的电话；原文未写明受援人法定代理人电话时留空，")
        append("绝不可用律师电话顶替。")
        if (mode == MODE_EXTRACT) {
            append("\n【粘贴文书拆解专用】原文明确写出的当事人姓名、身份证号、住址、电话、案号、金额等，如实照抄，不得改写；")
            append("允许合理推断：简称→全称、大小写金额互转、案由归纳、日期格式规范化——")
            append("推断得到的值直接写规范结果，值末尾不得追加任何核对类标注字样；")
            append("原文完全没有涉及的事实留空字符串，不得编造；")
            append("逐字段通扫清单，原文有提及就必须体现在对应字段，不得遗漏。")
            append("\n【案名自动识别】必须根据原文归纳案名填入顶层 caseName：" +
                "优先用『原告姓名与被告姓名+案由』（如『张三与李四民间借贷纠纷』），" +
                "刑事用『被告人姓名+涉嫌罪名』（如『王某盗窃案』），" +
                "无明确案由时用主要当事人姓名组合；原文完全无法判断时留空。" +
                "案名不是编造事实，属允许归纳项，直接填写、不得加任何核对类标注。")
        }
        if (flavor == Flavor.ELEMENT) {
            append("\n【要素式文书专用·极重要】每个字段的 hint 是官方原表原文骨架，")
            append("你必须原样保留其中的分行、同行多个要素、空格占位和 □/☑ 勾选框，")
            append("只在空白处填入内容、把你选中的 □ 改成 ☑；")
            append("绝不把原表『同一行内的多个要素』拆成多行，也不得增删 □ 勾选框。")
            append("\n【多个同类主体——必须用 repeatedRows，严禁合并塞进一行】")
            append("原文出现两个及以上同类当事人（原告、被告、第三人、申请执行人、被执行人、上诉人、被上诉人、")
            append("再审申请人、委托诉讼代理人、债权人、债务人、申请人、被申请人、答辩人、自诉人等任何一类）时，")
            append("不许用『原告一：…；原告二：…』『被执行人一：…；被执行人二：…』这类前缀把多人拼进 values 的同一个值；")
            append("必须在 repeatedRows 里用该主体行的 key（如 row_被执行人法人）输出一个数组，")
            append("按原文出现顺序每个主体一项，每项都是保留官方骨架、只填该主体自己信息、")
            append("并按该主体情况点亮 □ 的完整行文本；同时把 values 里该 key 留空，避免重复填入。")
            append("只有原文确有 2 个及以上同类主体时才用 repeatedRows；只有 1 个主体时仍走 values。")
            append("输出格式追加字段：\"repeatedRows\":{\"row_xxx\":[\"主体1完整行\",\"主体2完整行\"]}。")
            append("\n【带□的填写行——必须在空白处写入具体内容】")
            append("像「本金□：」「一般债务利息□：」「行为执行□」「交付特定物□」这类行，□只表示是否选择；")
            append("原文或指令提供了金额、标的物、履行方式等事实的，必须在 □/冒号后的空白处写明，")
            append("不能只改勾选框、更不能把内容丢弃；没有提供的事实留空并写入 missingChecklist，不得编造。")
            append("同一字段内的多行要素（如申请执行事项下的金钱给付、本金、一般债务利息、迟延履行利息、")
            append("其他费用、行为执行、交付特定物、其他）必须逐行返回，不得合并成一行或只返回勾选项。")
        }
    }

    // ---------------- 上下文 / 用户消息 ----------------

    /**
     * 字段清单 JSON（含当前值与骨架 hint），超长截断。
     * @param includeCurrent false 时不附带字段当前值——用于「仅复制提示词」场景，
     *                       避免把已填的案件信息一起带出去。
     */
    fun buildContextJson(fields: List<FillField>, includeCurrent: Boolean = true): String {
        val sb = StringBuilder()
        sb.append("{\n\"fields\": [\n")
        fields.forEachIndexed { i, f ->
            if (i > 0) sb.append(",\n")
            sb.append("{\"key\":\"${esc(f.key)}\",\"label\":\"${esc(f.label)}\"")
            if (includeCurrent) sb.append(",\"current\":\"${esc(f.current)}\"")
            if (f.hint.isNotBlank()) sb.append(",\"hint\":\"${esc(f.hint.take(MAX_HINT_CHARS))}\"")
            sb.append("}")
        }
        sb.append("\n]\n}")
        return sb.toString().take(MAX_CONTEXT_CHARS)
    }

    private fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\n", "\\n").replace("\r", "")

    /**
     * 智能截取超长原文：按段落保留开头（当事人/案号）与含关键词的事实、诉求段落，
     * 避免粗暴截前 N 字把关键事实丢掉。返回 (可见文本, 是否被裁剪)。
     */
    fun smartTruncateDocument(raw: String): Pair<String, Boolean> {
        if (raw.length <= MAX_DOCUMENT_SEND_CHARS) return raw to false
        val paras = raw.split(Regex("\\n+")).map { it.trim() }.filter { it.isNotBlank() }
        if (paras.isEmpty()) return raw.take(MAX_DOCUMENT_SEND_CHARS) to true
        val keyword = Regex("原告|被告|第三人|申请人|被申请人|案号|案由|诉讼请求|请求|事实|理由|查明|本院认为|判决|裁定|合同|借款|离婚|劳动|赔偿|责任|金额|日期|法院|仲裁")
        val head = paras.take(6) // 开头通常含当事人、案号
        val tail = paras.takeLast(4) // 结尾通常含落款、诉求
        val keyBody = paras.drop(6).dropLast(4).filter { keyword.containsMatchIn(it) }
        // 去重后拼接，保留原顺序观感：开头 + 关键段 + 结尾
        val picked = LinkedHashSet<String>()
        head.forEach { picked.add(it) }
        keyBody.forEach { picked.add(it) }
        tail.forEach { picked.add(it) }
        val sb = StringBuilder()
        for (p in picked) {
            if (sb.length + p.length + 1 > MAX_DOCUMENT_SEND_CHARS) break
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(p)
        }
        // 若关键段太少导致远未用满，回退为开头顺序截取，保证信息量
        if (sb.length < MAX_DOCUMENT_SEND_CHARS / 3) {
            return raw.take(MAX_DOCUMENT_SEND_CHARS) to true
        }
        return sb.toString() to true
    }

    private val PARTIAL_KV = Regex("\"([^\"\\\\]{1,64})\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")

    /**
     * 流式容错解析：从尚未闭合的 JSON 片段中提取已完整出现的 "key":"value"。
     * 只用于生成过程实时展示，最终结果仍以 [parseResponse] 为准。
     */
    fun parsePartialValues(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (m in PARTIAL_KV.findAll(raw)) {
            val key = m.groupValues[1]
            if (key in META_KEYS) continue
            val value = m.groupValues[2]
                .replace("\\n", "\n").replace("\\\"", "\"").replace("\\\\", "\\")
            if (value.isNotBlank()) out[key] = value
        }
        return out
    }

    fun buildUserMessage(
        fields: List<FillField>,
        instruction: String,
        mode: Int,
        document: String,
        includeCurrent: Boolean = true
    ): String = buildString {
        append("【任务】\n")
        append(instruction.trim().ifBlank {
            if (mode == MODE_EXTRACT) "从原文拆解并填入所有字段" else "补全所有空白字段"
        }).append("\n\n")
        if (mode == MODE_EXTRACT && document.isNotBlank()) {
            val visible = smartTruncateDocument(document.trim())
            append("【法律文书原文】\n").append(visible.first)
            if (visible.second) append("\n\n（原文较长，已优先保留当事人/事实/诉求等关键段落，请只依据以上可见内容提取）")
            append("\n\n")
        }
        append(if (includeCurrent) "【字段清单与当前值（JSON）】\n" else "【字段清单（JSON）】\n")
        append(buildContextJson(fields, includeCurrent))
        append("\n\n【输出要求】只输出 JSON：{\"values\":{\"字段名\":\"内容\"}," +
            "\"missingChecklist\":[],\"summary\":\"\"}")
    }

    /**
     * 外部大模型（豆包/通义/DeepSeek 网页版等）专用提示词：把系统指令 + 字段清单 + 原文
     * 拼成一段可整段复制的文本，用户粘到任意免费模型即可完成拆解，把返回的 JSON 粘回 App 填表。
     *
     * @param includeDocument false 时只生成「指令 + 字段清单」，案件原文由用户在外部模型里
     *                        单独粘贴；适合已经把原文贴进豆包对话、只想再发一段提示词的场景。
     */
    fun buildExternalPrompt(
        fields: List<FillField>,
        document: String,
        instruction: String,
        flavor: Flavor = Flavor.GENERIC,
        includeDocument: Boolean = true,
        /** 模块附加要求（如生成文书的类型清单与 docType 输出约定），空 = 不追加 */
        extraHint: String = ""
    ): String = buildString {
        append("你是一名法律文书字段拆解助手。请严格按下面的系统指令与任务要求处理文本。\n")
        append("最后只输出一个 JSON 对象，不要输出任何解释、注释或 Markdown 代码块标记。\n\n")
        append("========== 系统指令 ==========\n")
        append(systemPrompt(MODE_EXTRACT, flavor))
        append("\n\n========== 任务 ==========\n")
        if (includeDocument) {
            append(buildUserMessage(fields, instruction, MODE_EXTRACT, document, includeCurrent = true))
        } else {
            // 只复制提示词：不带案件原文，也不带字段当前值（current 里往往已有案件信息）
            append("【任务】\n")
            append(instruction.trim().ifBlank { "从原文拆解并填入所有字段" }).append("\n\n")
            append("【法律文书原文】\n")
            append("（用户会在本提示词之前或之后单独粘贴法律文书原文，请严格以那份原文为依据拆解，不要编造原文未提及的事实。）\n\n")
            append(buildUserMessage(fields, instruction, MODE_EXTRACT, "", includeCurrent = false))
        }
        append("\n\n========== 输出提醒 ==========\n")
        append("再次强调：只输出上面要求的 JSON（{\"values\":{...},\"missingChecklist\":[],\"summary\":\"\"}），")
        append("字段名必须原样使用【字段清单】里的 key，不得翻译、不得改名；")
        append("仅带数字序号的动态列表字段可按需递增序号扩展新 key（如 ev_10、ev_11），其余字段不得新增。")
        if (!includeDocument) {
            append("请只依据用户单独提供的【法律文书原文】拆解字段。")
        }
        if (extraHint.isNotBlank()) {
            append("\n\n========== 模块附加要求 ==========\n").append(extraHint.trim())
        }
    }

    // ---------------- 响应解析 ----------------

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val META_KEYS = setOf(
        "caseName", "signerName", "signDate", "values", "repeatedRows", "missingChecklist", "summary",
        "docTitle", "courtName", "docType"
    )

    /** 从 AI 文本中截取 JSON 对象（容错 ``` 包裹与前后废话） */
    fun extractJson(raw: String): String? {
        val cleaned = raw.trim()
            .removePrefix("```json").removePrefix("```JSON").removePrefix("```")
            .removeSuffix("```").trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        return if (start >= 0 && end > start) cleaned.substring(start, end + 1) else null
    }

    /** 解析 AI 响应：标准结构优先，兼容顶层平坦 map 与元字段散落 */
    fun parseResponse(raw: String): AiFillResult {
        val text = extractJson(raw) ?: return AiFillResult()
        val obj = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
        // 模型常把 docType 返回成数字（8）而非字符串；先规范化，避免整体落入平坦 map 兜底而丢元字段
        val normalized = obj?.let { normalizeDocType(it) }
        return runCatching {
            val r = json.decodeFromString<AiFillResult>(normalized?.toString() ?: text)
            // 标准结构：values 或 repeatedRows 任一非空即视为有效结果
            if (r.values.isNotEmpty() || r.repeatedRows.isNotEmpty()) return r
            if (obj == null) return r
            val flat = flatValues(obj)
            r.copy(
                caseName = r.caseName.ifBlank { obj["caseName"]?.stringValue().orEmpty() },
                signerName = r.signerName.ifBlank { obj["signerName"]?.stringValue().orEmpty() },
                signDate = r.signDate.ifBlank { obj["signDate"]?.stringValue().orEmpty() },
                values = flat,
                repeatedRows = r.repeatedRows.ifEmpty { parseRepeatedRows(obj) }
            )
        }.getOrElse {
            runCatching {
                val o = obj ?: return@runCatching AiFillResult()
                AiFillResult(
                    docType = o["docType"]?.stringValue().orEmpty(),
                    caseName = o["caseName"]?.stringValue().orEmpty(),
                    values = flatValues(o),
                    repeatedRows = parseRepeatedRows(o)
                )
            }.getOrDefault(AiFillResult())
        }
    }

    /** docType 允许模型返回数字或字符串，统一转成 JSON 字符串再解码 */
    private fun normalizeDocType(obj: JsonObject): JsonObject {
        val node = obj["docType"] as? JsonPrimitive ?: return obj
        if (node.isString) return obj
        return JsonObject(obj.toMap() + ("docType" to JsonPrimitive(node.content.trim())))
    }

    private fun flatValues(obj: JsonObject): Map<String, String> =
        obj.filterKeys { it !in META_KEYS }.mapValues { (_, v) -> v.stringValue() }

    /** 容错解析 repeatedRows：值应是字符串数组，单个字符串也兼容为单元素数组 */
    private fun parseRepeatedRows(obj: JsonObject): Map<String, List<String>> {
        val node = obj["repeatedRows"] as? JsonObject ?: return emptyMap()
        return node.mapValues { (_, v) ->
            when (v) {
                is kotlinx.serialization.json.JsonArray -> v.map { it.stringValue() }.filter { it.isNotBlank() }
                else -> listOf(v.stringValue()).filter { it.isNotBlank() }
            }
        }.filterValues { it.isNotEmpty() }
    }

    private fun JsonElement.stringValue(): String = (this as? kotlinx.serialization.json.JsonPrimitive)
        ?.content?.trim().orEmpty()

    /**
     * 把用户在预览区的手动修改覆盖到 AI 结果上：案名 + 各字段值。
     * [editedValues] 里存在的 key 用改后值替换，其余沿用 AI 原值；
     * [editedCaseName] 非空时替换案名，否则沿用 AI 案名。
     */
    fun applyEdits(
        base: AiFillResult,
        editedValues: Map<String, String>,
        editedCaseName: String
    ): AiFillResult = base.copy(
        caseName = editedCaseName.ifBlank { base.caseName },
        values = base.values.mapValues { (k, v) -> editedValues[k] ?: v }
    )

    // ---------------- 通用合并规则 ----------------

    /**
     * 通用的「值过滤 + 不覆盖」规则，返回可直接交给 Adapter 写回的键值对。
     * Adapter 拿到 [MergeOutcome.values] 后按自己的模型写回（要素式在此之后跑骨架 reflow）。
     */
    fun mergeValues(
        fields: List<FillField>,
        result: AiFillResult,
        overwrite: Boolean,
        selectedKeys: Set<String>? = null
    ): MergeOutcome {
        val valid = fields.map { it.key }.toSet()
        val current = fields.associate { it.key to it.current }
        val applied = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        val values = LinkedHashMap<String, String>()
        for ((key, raw) in result.values) {
            val v = raw.trim()
            if (key !in valid || v.isBlank()) { skipped += key; continue }
            if (selectedKeys != null && key !in selectedKeys) { skipped += key; continue }
            val old = current[key].orEmpty()
            if (!overwrite && old.isNotBlank()) { skipped += key; continue }
            values[key] = v
            applied += key
        }
        return MergeOutcome(values, applied, skipped)
    }
}
