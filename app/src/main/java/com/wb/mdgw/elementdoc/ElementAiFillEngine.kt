package com.wb.mdgw.elementdoc

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 要素式文书「AI 按字段回填」纯 JVM 引擎（无 Android 依赖，可单测）。
 *
 * 流程：
 *  1. [buildContextJson] 把当前草稿的可填字段（原表行 / 表格 / 附件表）序列化为紧凑 JSON，
 *     每个字段给 AI 一个稳定 key：row_<id> / grid_<id>_<列> / att_<附件>_<行>_<列>；
 *  2. AI 按相同 key 返回 JSON（见 [AiFillResult]）；
 *  3. [parseResponse] 容错解析（去 ``` 包裹 / 兼容平坦 map）；
 *  4. [merge] 只把 AI 返回的非空值合并进草稿，默认不覆盖用户已填内容。
 *
 * 防幻觉约束写在 [SYSTEM_PROMPT]：不得编造当事人身份信息、案号、金额；
 * 只补全表述性要素，不确定的写「待核对」。
 */
object ElementAiFillEngine {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    const val SYSTEM_PROMPT =
        "你是中国执业律师的要素式文书填表助手。用户会给出一份最高法要素式文书的可填字段清单（JSON）。" +
            "请按同样的 key 返回填充后的 JSON，格式严格为：\n" +
            "{\"caseName\":\"案名\",\"signerName\":\"签名人\",\"signDate\":\"日期\"," +
            "\"values\":{\"row_xxx\":\"填写内容\", ...}}\n" +
            "硬性要求：1) 只输出 JSON，不要任何解释、不要 markdown 代码块；" +
            "2) values 的 key 必须来自用户给的字段清单，不得新增；" +
            "3) 不得编造当事人姓名、身份证号、住址、联系电话、案号、金额等事实信息——" +
            "这些字段若用户未提供就留空字符串；" +
            "4) 只补全「诉讼请求」「事实与理由」「证据说明」等表述性要素，措辞严谨、客观；" +
            "5) 法律依据不确定时写「（待核对）」，不得写具体条号；" +
            "6) 用户已填内容的字段保持原样，不要改写；" +
            "7) 极重要：每个字段的 hint 是官方原表原文骨架，你必须原样保留其中的分行、同行多个要素、" +
            "空格占位和 □/☑ 勾选框，只在空白处填入内容、把你选中的 □ 改成 ☑；" +
            "绝不把原表同一行的多个要素拆成多行，也不得增删 □ 勾选框。"

    /**
     * 「粘贴法律文书 → 拆解要素」专用系统提示词。
     * 与 [SYSTEM_PROMPT] 的区别：本场景允许从原文**合理推断**当事人简称→全称、
     * 案由、金额大小写互转等，但推断项必须标注「（待核对）」，绝不凭空编造原文未涉及的事实。
     */
    const val SYSTEM_PROMPT_EXTRACT =
        "你是中国执业律师的要素拆解助手。用户会粘贴一份起诉状/答辩状/代理词等法律文书原文，" +
            "并给出最高法要素式文书的可填字段清单（JSON）。请从原文中拆解要素，按相同 key 返回 JSON：\n" +
            "{\"caseName\":\"案名\",\"signerName\":\"签名人\",\"signDate\":\"日期\"," +
            "\"values\":{\"row_xxx\":\"提取内容\", ...}}\n" +
            "硬性要求：1) 只输出 JSON，不要解释、不要 markdown 代码块；" +
            "2) values 的 key 必须来自字段清单，不得新增；" +
            "3) 原文明确写出的当事人姓名、身份证号、住址、电话、案号、金额等，**如实照抄**，不得改写；" +
            "4) 允许合理推断：如当事人简称→全称、大小写金额互转、案由归纳、日期格式规范化、" +
            "从「事实与理由」提炼争点——但凡推断或原文未直接写出的内容，值末尾必须加「（待核对）」；" +
            "5) 原文完全没有涉及的事实留空字符串，不得编造；" +
            "6) 每个字段只取原文对应内容，不要把多个无关事实拼进同一字段；" +
            "7) 法律依据不确定时写「（待核对）」，不得写具体条号；" +
            "8)【最重要·逐行通扫】每个字段的 officialTemplate 是官方原表该行原文骨架。" +
            "values 里每个值必须是【保留该行全部官方前缀文字、换行、同行多个要素、空格占位和 □/☑ 勾选框的" +
            "完整行文本】，你只把提取到的事实填入空白处、把原文命中的 □ 改为 ☑（未命中的保持 □）；" +
            "绝不能只填孤立的值、绝不能把同一行的多个要素拆成多行、绝不能增删勾选框。" +
            "你可以自行判断勾选哪一项。" +
            "9)【防遗漏】逐行通扫字段清单，尤其是长勾选项（权利种类/侵权方式/请求事项/是否类），" +
            "原文有提及就必须在该行体现；材料未提供的重要缺口写入 missingChecklist 数组提醒律师补填。"

    /** AI 回填指令（快捷提示） */
    val QUICK_PROMPTS = listOf(
        "补全所有空白的表述性要素",
        "润色诉讼请求使其更严谨",
        "完善事实与理由的逻辑",
        "生成证据清单说明"
    )

    /** 「粘贴文书拆解」模式下的快捷指令 */
    val EXTRACT_PROMPTS = listOf(
        "从原文拆解并填入所有要素",
        "只提取当事人信息与案号",
        "只提取诉讼请求与事实理由",
        "只提取证据清单"
    )

    @Serializable
    data class AiFillResult(
        val caseName: String = "",
        val signerName: String = "",
        val signDate: String = "",
        val values: Map<String, String> = emptyMap(),
        /** 材料未提供、建议人工补填的缺口要素（参照官方批量转写引擎） */
        val missingChecklist: List<String> = emptyList(),
        /** 一句话概述本次填入 */
        val summary: String = ""
    )

    data class FillField(val key: String, val label: String, val hint: String)

    data class MergeResult(
        val draft: ElementDraft,
        val appliedKeys: List<String>,
        val skippedKeys: List<String>
    )

    /** 字段 key 前缀 */
    const val ROW_PREFIX = "row_"
    const val GRID_PREFIX = "grid_"
    const val ATT_PREFIX = "att_"

    // ---------------- 上下文构建 ----------------

    /** 收集所有可填字段（不含 notice/section），给 AI 稳定 key */
    fun collectFields(template: SpcTemplate): List<FillField> {
        val out = mutableListOf<FillField>()
        for (row in template.rows) {
            when (row.kind) {
                "notice", "section" -> continue
                "grid" -> {
                    row.cells.forEachIndexed { ci, cell ->
                        out += FillField(
                            key = "$GRID_PREFIX${row.id}_$ci",
                            label = "${row.label.ifBlank { "表格" }} 第${ci + 1}栏",
                            hint = cell.take(60)
                        )
                    }
                }
                "field", "guide", "full_input" -> {
                    out += FillField(
                        key = "$ROW_PREFIX${row.id}",
                        label = row.label.ifBlank { row.kind },
                        // 传完整官方原文骨架：AI 必须据此原样保留分行/同行/勾选框
                        hint = row.templateText
                    )
                }
            }
        }
        template.attachments.forEachIndexed { ai, att ->
            att.rows.forEachIndexed { ri, cells ->
                cells.forEachIndexed { ci, cell ->
                    out += FillField(
                        key = "$ATT_PREFIX${ai}_${ri}_$ci",
                        label = "${att.title} 第${ri + 1}行 ${att.columns.getOrNull(ci).orEmpty()}",
                        hint = cell.take(60)
                    )
                }
            }
        }
        return out
    }

    /**
     * 构建给 AI 的上下文 JSON：文书标题 + 元信息 + 字段清单（含当前值）。
     * 上下文截断到 [MAX_CONTEXT_CHARS] 字，避免超出模型上下文。
     */
    fun buildContextJson(template: SpcTemplate, draft: ElementDraft): String {
        val fields = collectFields(template)
        val sb = StringBuilder()
        sb.append("{\n")
        sb.append("\"docTitle\": \"${esc(template.displayName)}\",\n")
        sb.append("\"caseName\": \"${esc(draft.caseName)}\",\n")
        sb.append("\"signerName\": \"${esc(draft.signerName)}\",\n")
        sb.append("\"signDate\": \"${esc(draft.signDate)}\",\n")
        sb.append("\"fields\": [\n")
        fields.forEachIndexed { i, f ->
            if (i > 0) sb.append(",\n")
            val current = currentValue(template, draft, f.key)
            sb.append("{\"key\":\"${esc(f.key)}\",\"label\":\"${esc(f.label)}\",")
            sb.append("\"hint\":\"${esc(f.hint)}\",\"current\":\"${esc(current)}\"}")
        }
        sb.append("\n]\n}")
        return sb.toString().take(MAX_CONTEXT_CHARS)
    }

    const val MAX_CONTEXT_CHARS = 24000

    private fun currentValue(template: SpcTemplate, draft: ElementDraft, key: String): String = when {
        key.startsWith(ROW_PREFIX) -> {
            val id = key.removePrefix(ROW_PREFIX)
            draft.rowValues[id] ?: template.rows.firstOrNull { it.id == id }?.templateText.orEmpty()
        }
        key.startsWith(GRID_PREFIX) -> {
            val rest = key.removePrefix(GRID_PREFIX)
            val id = rest.substringBeforeLast("_")
            val ci = rest.substringAfterLast("_").toIntOrNull() ?: -1
            draft.gridValues[id]?.getOrNull(ci)
                ?: template.rows.firstOrNull { it.id == id }?.cells?.getOrNull(ci).orEmpty()
        }
        key.startsWith(ATT_PREFIX) -> {
            val parts = key.removePrefix(ATT_PREFIX).split("_")
            if (parts.size == 3) {
                val ai = parts[0].toIntOrNull() ?: -1
                val ri = parts[1].toIntOrNull() ?: -1
                val ci = parts[2].toIntOrNull() ?: -1
                draft.attachmentRows[ai]?.getOrNull(ri)?.getOrNull(ci)
                    ?: template.attachments.getOrNull(ai)?.rows?.getOrNull(ri)?.getOrNull(ci).orEmpty()
            } else ""
        }
        else -> ""
    }

    /** 字段在官方原表里的默认值/提示文字（用于判断是否为用户已填） */
    private fun templateDefaultValue(template: SpcTemplate, key: String): String? = when {
        key.startsWith(ROW_PREFIX) ->
            template.rows.firstOrNull { "$ROW_PREFIX${it.id}" == key }?.templateText
        key.startsWith(GRID_PREFIX) -> {
            val rest = key.removePrefix(GRID_PREFIX)
            val id = rest.substringBeforeLast("_")
            val ci = rest.substringAfterLast("_").toIntOrNull() ?: -1
            template.rows.firstOrNull { it.id == id }?.cells?.getOrNull(ci)
        }
        key.startsWith(ATT_PREFIX) -> {
            val parts = key.removePrefix(ATT_PREFIX).split("_")
            if (parts.size == 3) {
                val ai = parts[0].toIntOrNull() ?: -1
                val ri = parts[1].toIntOrNull() ?: -1
                val ci = parts[2].toIntOrNull() ?: -1
                template.attachments.getOrNull(ai)?.rows?.getOrNull(ri)?.getOrNull(ci)
            } else null
        }
        else -> null
    }

    private fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\n", "\\n").replace("\r", "")

    // ---------------- 响应解析 ----------------

    /** 从 AI 文本中截取 JSON 对象（容错 ```json 包裹与前后废话） */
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
            // 平坦 map 兼容：把非元字段的键值对都视为 values
            val obj = json.parseToJsonElement(jsonText) as? JsonObject ?: return r
            val meta = setOf("caseName", "signerName", "signDate", "values", "docTitle", "missingChecklist", "summary", "courtName")
            val values = obj.filterKeys { it !in meta }.mapValues { (_, v) ->
                (v as? JsonElement)?.toString()?.trim('"') ?: ""
            }
            r.copy(
                caseName = r.caseName.ifBlank { obj["caseName"]?.toString()?.trim('"').orEmpty() },
                signerName = r.signerName.ifBlank { obj["signerName"]?.toString()?.trim('"').orEmpty() },
                signDate = r.signDate.ifBlank { obj["signDate"]?.toString()?.trim('"').orEmpty() },
                values = values
            )
        }.getOrElse {
            // 结构解析失败时退化为平坦 map
            runCatching {
                val obj = json.parseToJsonElement(jsonText) as? JsonObject ?: return@runCatching AiFillResult()
                AiFillResult(values = obj.mapValues { (_, v) -> v.toString().trim('"') })
            }.getOrDefault(AiFillResult())
        }
    }

    // ---------------- 骨架回填（保原格式 + 勾选对齐） ----------------

    /** 骨架行是否含官方固定结构（勾选框或多行标签），需要走回填而不是整行覆盖 */
    fun shouldReflow(skeleton: String): Boolean {
        if (skeleton.isBlank()) return false
        if (skeleton.contains('□') || skeleton.contains('☑')) return true
        // 多行且多数行是「标签：」结构 → 视为官方骨架
        val lines = skeleton.lines().filter { it.isNotBlank() }
        if (lines.size < 2) return false
        val labeled = lines.count { it.contains('：') || it.contains(':') }
        return labeled >= lines.size / 2
    }

    /**
     * 按 label + 顺序，把 AI 值里的勾选状态对齐到骨架的 □ 上。
     * 返回与 [skeleton] 等长、框数量一致、勾选状态按 AI 判断的文本。
     */
    fun alignCheckboxesToSkeleton(aiValue: String, skeleton: String): String {
        val skelTokens = ElementEngine.parseCheckboxTokens(skeleton)
        if (skelTokens.isEmpty()) return skeleton
        val aiTokens = ElementEngine.parseCheckboxTokens(aiValue)
        if (aiTokens.isEmpty()) return skeleton // AI 没给勾选信息，保留骨架原状
        val used = BooleanArray(aiTokens.size)
        // 先按 label 精确匹配，再按序号兜底
        val wantChecked = BooleanArray(skelTokens.size)
        skelTokens.forEachIndexed { si, st ->
            var aiIdx = aiTokens.withIndex().firstOrNull { iv -> !used[iv.index] && iv.value.label == st.label }?.index ?: -1
            // 仅当 AI 框数与骨架一致时按序号兜底，避免「是□ 否□」对「否☑」时误勾到「是」
            if (aiIdx < 0 && aiTokens.size == skelTokens.size) {
                aiIdx = aiTokens.withIndex().firstOrNull { iv -> !used[iv.index] && iv.value.index == si }?.index ?: -1
            }
            if (aiIdx >= 0) {
                used[aiIdx] = true
                wantChecked[si] = aiTokens[aiIdx].checked
            } else {
                wantChecked[si] = st.checked
            }
        }
        var out = skeleton
        skelTokens.forEachIndexed { si, st ->
            if (wantChecked[si] != st.checked) out = ElementEngine.toggleCheckboxAtIndex(out, st.index)
        }
        return out
    }

    /** 取一行的中文标签关键词（第一个「：」前的内容），用于把 AI 行匹配回骨架行 */
    private fun lineLabel(line: String): String =
        (line.substringBefore('：').substringBefore(':').replace(Regex("[□☑\\s]"), ""))
            .take(24)

    /**
     * 以官方原表文本为骨架，把 AI 值回填进去：
     *  - 只输出骨架的行数与分行（同一行多个要素不会被拆行）；
     *  - □/☑ 数量、位置以骨架为准，勾选状态按 AI 判断自动点亮；
     *  - AI 对应行的文本内容合并进骨架行（保留骨架固定文字与同行空格）。
     */
    fun reflowToTemplate(aiValue: String, skeleton: String): String {
        val ai = aiValue.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (skeleton.isBlank()) return ai
        if (ai.isBlank()) return skeleton
        if (!shouldReflow(skeleton)) return ai
        // AI 值若完全不带骨架特征（既无勾选框，也不含骨架标签），视为纯文本直接返回，
        // 避免强行套骨架反而丢失 AI 填入的内容
        val skelLines = skeleton.replace("\r\n", "\n").split('\n')
        val aiHasStructure = ai.contains('□') || ai.contains('☑') ||
            skelLines.any { l -> val lab = lineLabel(l); lab.isNotBlank() && ai.contains(lab) }
        if (!aiHasStructure) return ai

        val aiLines = ai.split('\n').map { it.trim() }.filter { it.isNotBlank() }
        val checked = alignCheckboxesToSkeleton(ai, skeleton)
        val checkedLines = checked.split('\n')

        return skelLines.mapIndexed { idx, skelLine ->
            if (skelLine.isBlank()) return@mapIndexed ""
            var line = checkedLines.getOrNull(idx) ?: skelLine
            val label = lineLabel(skelLine)
            if (label.isNotBlank()) {
                // 在 AI 行里找同一标签的行：优先同名，其次包含该标签
                val aiLine = aiLines.firstOrNull { lineLabel(it) == label }
                    ?: aiLines.firstOrNull { it.contains(label) }
                if (aiLine != null && ElementEngine.parseCheckboxTokens(skelLine).isEmpty()) {
                    // 无勾选框的纯文本行：用 AI 的填写内容（去标签）替换骨架占位
                    val aiText = aiLine.substringAfter('：').substringAfter(':').trim()
                    val skelLabelEnd = skelLine.indexOf('：').let { if (it >= 0) it else skelLine.indexOf(':') }
                    line = if (skelLabelEnd >= 0 && aiText.isNotBlank()) {
                        skelLine.substring(0, skelLabelEnd + 1) + " " + aiText
                    } else skelLine
                }
            }
            line
        }.joinToString("\n")
    }

    // ---------------- 合并 ----------------

    /**
     * 把 AI 结果合并进草稿。
     * @param overwriteExisting true=覆盖用户已填内容；false=仅填补空白（默认）
     */
    fun merge(
        template: SpcTemplate,
        draft: ElementDraft,
        result: AiFillResult,
        overwriteExisting: Boolean = false
    ): MergeResult {
        val validKeys = collectFields(template).map { it.key }.toSet()
        val newRows = draft.rowValues.toMutableMap()
        val newGrid = draft.gridValues.toMutableMap()
        val newAtt = draft.attachmentRows.toMutableMap()
        val applied = mutableListOf<String>()
        val skipped = mutableListOf<String>()

        for ((key, value) in result.values) {
            val v = value.trim()
            if (key !in validKeys) { skipped += key; continue }
            if (v.isBlank()) { skipped += key; continue }
            val old = currentValue(template, draft, key)
            val templateDefault = templateDefaultValue(template, key)
            // 模板自带的提示文字算占位符（可填），用户手填的内容才算"已填"（默认不覆盖）
            val isPlaceholder = old.isBlank() || old == templateDefault
            if (!overwriteExisting && !isPlaceholder && old.isNotBlank()) {
                skipped += key; continue
            }
            when {
                key.startsWith(ROW_PREFIX) -> {
                    val skeleton = templateDefaultValue(template, key).orEmpty()
                    // 有官方骨架的行：以骨架为准回填（保分行/同行/勾选框）；否则整行覆盖
                    newRows[key.removePrefix(ROW_PREFIX)] =
                        if (shouldReflow(skeleton)) reflowToTemplate(v, skeleton) else v
                }
                key.startsWith(GRID_PREFIX) -> {
                    val rest = key.removePrefix(GRID_PREFIX)
                    val id = rest.substringBeforeLast("_")
                    val ci = rest.substringAfterLast("_").toIntOrNull() ?: continue
                    val cells = (newGrid[id] ?: template.rows.firstOrNull { it.id == id }?.cells ?: emptyList()).toMutableList()
                    while (cells.size <= ci) cells += ""
                    cells[ci] = v
                    newGrid[id] = cells
                }
                key.startsWith(ATT_PREFIX) -> {
                    val parts = key.removePrefix(ATT_PREFIX).split("_")
                    if (parts.size != 3) continue
                    val ai = parts[0].toIntOrNull() ?: continue
                    val ri = parts[1].toIntOrNull() ?: continue
                    val ci = parts[2].toIntOrNull() ?: continue
                    val att = template.attachments.getOrNull(ai) ?: continue
                    val rows = (newAtt[ai] ?: att.rows).map { it.toMutableList() }.toMutableList()
                    while (rows.size <= ri) rows += MutableList(att.columns.size.coerceAtLeast(1)) { "" }
                    while (rows[ri].size <= ci) rows[ri] += ""
                    rows[ri][ci] = v
                    newAtt[ai] = rows.map { it.toList() }
                }
            }
            applied += key
        }

        val mergeMeta = { ai: String, old: String ->
            if (ai.isNotBlank() && (overwriteExisting || old.isBlank())) ai else old
        }
        val merged = draft.copy(
            caseName = mergeMeta(result.caseName.trim(), draft.caseName),
            signerName = mergeMeta(result.signerName.trim(), draft.signerName),
            signDate = mergeMeta(result.signDate.trim(), draft.signDate),
            rowValues = newRows,
            gridValues = newGrid,
            attachmentRows = newAtt
        )
        return MergeResult(merged, applied, skipped)
    }

    /** 构建给 AI 的完整用户消息（系统提示词单独传） */
    fun buildUserMessage(template: SpcTemplate, draft: ElementDraft, instruction: String): String = buildString {
        append("【任务】\n").append(instruction).append("\n\n")
        append("【字段清单与当前值（JSON）】\n")
        append(buildContextJson(template, draft))
        append("\n\n【输出要求】只输出 JSON：{\"caseName\":\"\",\"signerName\":\"\",\"signDate\":\"\",\"values\":{\"row_xxx\":\"内容\"}}")
    }

    /** 粘贴文书原文的最大字符数（防止超出模型上下文） */
    const val MAX_DOCUMENT_CHARS = 30000

    /**
     * 构建「粘贴法律文书 → 拆解要素」的用户消息。
     * 原文超过 [MAX_DOCUMENT_CHARS] 时截断并明确告知 AI 只依据可见部分提取。
     */
    fun buildUserMessageFromDocument(
        template: SpcTemplate,
        draft: ElementDraft,
        document: String,
        instruction: String
    ): String {
        val raw = document.trim()
        val truncated = raw.length > MAX_DOCUMENT_CHARS
        val visible = if (truncated) raw.substring(0, MAX_DOCUMENT_CHARS) else raw
        return buildString {
            append("【任务】\n").append(instruction.trim().ifBlank { "从原文拆解并填入所有要素" }).append("\n\n")
            append("【法律文书原文】\n")
            append(visible)
            if (truncated) append("\n\n（原文过长，仅提供前 $MAX_DOCUMENT_CHARS 字，请只依据以上可见内容提取）")
            append("\n\n【字段清单与当前值（JSON）】\n")
            append(buildContextJson(template, draft))
            append("\n\n【输出要求】只输出 JSON：{\"caseName\":\"\",\"signerName\":\"\",\"signDate\":\"\"," +
            "\"values\":{\"row_xxx\":\"保留官方原文并填好内容、把命中□改为☑的完整行文本（推断项加（待核对））\"}," +
            "\"missingChecklist\":[\"材料未提供建议补填的要素\"],\"summary\":\"一句话概述\"}")
        }
    }
}
