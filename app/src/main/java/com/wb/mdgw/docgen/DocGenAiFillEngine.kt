package com.wb.mdgw.docgen

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 生成文书模块「AI 填表」纯 JVM 引擎（无 Android 依赖，可单测）。
 *
 * 与要素式文书（[com.wb.mdgw.elementdoc.ElementAiFillEngine]）的区别：
 * 本模块字段是 `key::value` 结构（占位符 key + 中文别名/标签），没有官方原表骨架，
 * 因此不做 reflowToTemplate，AI 返回的值直接填入对应 key。
 *
 * 流程：
 *  1. [collectFields] 把 FieldDoc 的可填字段序列化成稳定 key 清单给 AI；
 *  2. AI 按同样 key 返回 JSON；
 *  3. [parseResponse] 容错解析（去 ``` 包裹 / 兼容平坦 map）；
 *  4. [merge] 只把 AI 返回的非空值写回对应字段，默认不覆盖用户已填内容。
 *
 * 两种模式：
 *  - 指令补全（[SYSTEM_PROMPT]）：只补表述性要素，不编造事实；
 *  - 粘贴文书拆解（[SYSTEM_PROMPT_EXTRACT]）：从起诉状/答辩状原文拆到各 key，
 *    原文事实如实照抄，推断项标注「（待核对）」。
 */
object DocGenAiFillEngine {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** 指令补全模式系统提示词 */
    const val SYSTEM_PROMPT =
        "你是中国执业律师的文书填表助手。用户会给出一份文书的字段清单（JSON，含 key/中文标签/当前值）。" +
            "请按同样的 key 返回填充后的 JSON，格式严格为：\n" +
            "{\"values\":{\"weitr\":\"填写内容\", ...},\"missingChecklist\":[\"缺口\"],\"summary\":\"一句话概述\"}\n" +
            "硬性要求：1) 只输出 JSON，不要任何解释、不要 markdown 代码块；" +
            "2) values 的 key 必须来自用户给的字段清单，不得新增、不得改名；" +
            "3) 不得编造当事人姓名、身份证号、住址、联系电话、案号、金额等事实信息——" +
            "这些字段若用户未提供就留空字符串；" +
            "4) 只补全「诉讼请求」「事实与理由」「代理意见」等表述性内容，措辞严谨、客观；" +
            "5) 法律依据不确定时写「（待核对）」，不得写具体条号；" +
            "6) 用户已填内容（current 非空）保持原样，不要改写；" +
            "7) 材料未提供的重要缺口写入 missingChecklist 提醒律师补填。"

    /** 粘贴法律文书拆解模式系统提示词 */
    const val SYSTEM_PROMPT_EXTRACT =
        "你是中国执业律师的要素拆解助手。用户会粘贴一份起诉状/答辩状/代理词等法律文书原文，" +
            "并给出文书字段清单（JSON，含 key/中文标签/当前值）。请从原文拆解要素，" +
            "按相同 key 返回 JSON：\n" +
            "{\"values\":{\"weitr\":\"提取内容\", ...},\"missingChecklist\":[\"缺口\"],\"summary\":\"一句话概述\"}\n" +
            "硬性要求：1) 只输出 JSON，不要解释、不要 markdown 代码块；" +
            "2) values 的 key 必须来自字段清单，不得新增或改名；" +
            "3) 原文明确写出的当事人姓名、身份证号、住址、电话、案号、金额等，如实照抄，不得改写；" +
            "4) 允许合理推断：简称→全称、大小写金额互转、案由归纳、日期格式规范化——" +
            "但凡推断或原文未直接写出的内容，值末尾必须加「（待核对）」；" +
            "5) 原文完全没有涉及的事实留空字符串，不得编造；" +
            "6) 每个字段只取原文对应内容，不要把多个无关事实拼进同一字段；" +
            "7) 法律依据不确定时写「（待核对）」，不得写具体条号；" +
            "8)【防遗漏】逐字段通扫清单，原文有提及就必须体现在对应 key；" +
            "材料未提供的重要缺口写入 missingChecklist 数组提醒律师补填。"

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

    @Serializable
    data class AiFillResult(
        val values: Map<String, String> = emptyMap(),
        val missingChecklist: List<String> = emptyList(),
        val summary: String = ""
    )

    data class FillField(val key: String, val label: String, val current: String)

    data class MergeResult(
        val lines: List<RuleLine>,
        val appliedKeys: List<String>,
        val skippedKeys: List<String>
    )

    const val MAX_CONTEXT_CHARS = 24000
    const val MAX_DOCUMENT_CHARS = 30000

    // ---------------- 上下文构建 ----------------

    /** 收集所有可填字段（type=field），别名优先作中文标签 */
    fun collectFields(doc: FieldDoc): List<FillField> = doc.fieldLines().map { line ->
        FillField(
            key = line.key,
            label = line.alias.ifBlank { FieldLabels.labelOf(line.key).orEmpty() }.ifBlank { line.key },
            current = line.value
        )
    }

    /** 构建给 AI 的字段清单 JSON（含当前值），超长截断 */
    fun buildContextJson(doc: FieldDoc): String {
        val sb = StringBuilder()
        sb.append("{\n\"fields\": [\n")
        collectFields(doc).forEachIndexed { i, f ->
            if (i > 0) sb.append(",\n")
            sb.append("{\"key\":\"${esc(f.key)}\",\"label\":\"${esc(f.label)}\",")
            sb.append("\"current\":\"${esc(f.current)}\"}")
        }
        sb.append("\n]\n}")
        return sb.toString().take(MAX_CONTEXT_CHARS)
    }

    private fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\n", "\\n").replace("\r", "")

    /** 指令补全模式的完整用户消息 */
    fun buildUserMessage(doc: FieldDoc, instruction: String): String = buildString {
        append("【任务】\n").append(instruction).append("\n\n")
        append("【字段清单与当前值（JSON）】\n").append(buildContextJson(doc))
        append("\n\n【输出要求】只输出 JSON：{\"values\":{\"weitr\":\"内容\"},\"missingChecklist\":[],\"summary\":\"\"}")
    }

    /** 粘贴文书拆解模式的完整用户消息 */
    fun buildUserMessageFromDocument(doc: FieldDoc, document: String, instruction: String): String {
        val raw = document.trim()
        val truncated = raw.length > MAX_DOCUMENT_CHARS
        val visible = if (truncated) raw.substring(0, MAX_DOCUMENT_CHARS) else raw
        return buildString {
            append("【任务】\n").append(instruction.trim().ifBlank { "从原文拆解并填入所有字段" }).append("\n\n")
            append("【法律文书原文】\n").append(visible)
            if (truncated) append("\n\n（原文过长，仅提供前 $MAX_DOCUMENT_CHARS 字，请只依据以上可见内容提取）")
            append("\n\n【字段清单与当前值（JSON）】\n").append(buildContextJson(doc))
            append("\n\n【输出要求】只输出 JSON：{\"values\":{\"weitr\":\"提取内容（推断项加（待核对））\"}," +
                "\"missingChecklist\":[\"材料未提供建议补填的字段\"],\"summary\":\"一句话概述\"}")
        }
    }

    // ---------------- 响应解析 ----------------

    /** 从 AI 文本中截取 JSON 对象（容错 ``` 包裹与前后废话） */
    fun extractJson(raw: String): String? {
        val cleaned = raw.trim()
            .removePrefix("```json").removePrefix("```JSON").removePrefix("```")
            .removeSuffix("```").trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        return if (start >= 0 && end > start) cleaned.substring(start, end + 1) else null
    }

    /** 解析 AI 响应：优先标准结构，兼容「顶层直接 key→value」的平坦 map */
    fun parseResponse(raw: String): AiFillResult {
        val jsonText = extractJson(raw) ?: return AiFillResult()
        return runCatching {
            val r = json.decodeFromString<AiFillResult>(jsonText)
            if (r.values.isNotEmpty()) return r
            val obj = json.parseToJsonElement(jsonText) as? JsonObject ?: return r
            val meta = setOf("values", "missingChecklist", "summary")
            val values = obj.filterKeys { it !in meta }.mapValues { (_, v) ->
                (v as? JsonElement)?.toString()?.trim('"') ?: ""
            }
            r.copy(values = values)
        }.getOrElse {
            runCatching {
                val obj = json.parseToJsonElement(jsonText) as? JsonObject ?: return@runCatching AiFillResult()
                AiFillResult(values = obj.mapValues { (_, v) -> v.toString().trim('"') })
            }.getOrDefault(AiFillResult())
        }
    }

    // ---------------- 合并 ----------------

    /**
     * 把 AI 结果按 key 合并回字段行。
     * @param overwriteExisting true=覆盖用户已填；false=仅填补空白（默认）
     */
    fun merge(doc: FieldDoc, result: AiFillResult, overwriteExisting: Boolean = false): MergeResult {
        val validKeys = collectFields(doc).map { it.key }.toSet()
        val applied = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        val valueByKey = HashMap<String, String>()
        for ((key, value) in result.values) {
            val v = value.trim()
            if (key !in validKeys) { skipped += key; continue }
            if (v.isBlank()) { skipped += key; continue }
            val old = doc.fieldLines().firstOrNull { it.key == key }?.value.orEmpty()
            if (!overwriteExisting && old.isNotBlank()) { skipped += key; continue }
            valueByKey[key] = v
            applied += key
        }
        val newLines = doc.lines.map { line ->
            if (line.isField && valueByKey.containsKey(line.key)) {
                RuleLine(line.type, line.key, valueByKey[line.key] ?: line.value, line.text, line.alias)
            } else line
        }
        return MergeResult(newLines, applied, skipped)
    }
}
