package com.wb.mdgw.elementdoc

import com.wb.mdgw.aifill.AiFillCore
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
            "绝不把原表同一行的多个要素拆成多行，也不得增删 □ 勾选框。" +
            "8)【带□的填写行必须在空白处写内容】像「本金□：」「一般债务利息□：」「行为执行□」" +
            "「交付特定物□」这类行，□只表示是否选择；原文或指令提供了金额、标的物、履行方式的，" +
            "必须在 □/冒号后写明，不能只改勾选框就交差；没提供的留空并写入 missingChecklist，不得编造。" +
            "申请执行事项下的金钱给付、本金、利息、其他费用、行为执行、交付特定物、其他必须逐行返回，不得合并成一行。"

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
            "9)【同类当事人多主体——绝不合并塞一行】原文有 2 个及以上同类当事人（原告/被告/第三人/" +
            "申请执行人/被执行人/上诉人/被上诉人/委托诉讼代理人等任一类）时，" +
            "禁止用『当事人一：…；当事人二：…』前缀把多人拼进 values 的同一个值；" +
            "改用 repeatedRows：key 用该主体行的 row_xxx，值是按原文顺序每个主体一项的完整行文本数组，" +
            "同时把 values 里该 key 留空；只有 1 个主体时仍走 values。" +
            "10)【防遗漏】逐行通扫字段清单，尤其是长勾选项（权利种类/侵权方式/请求事项/是否类），" +
            "原文有提及就必须在该行体现；材料未提供的重要缺口写入 missingChecklist 数组提醒律师补填。" +
            "11)【带□填写行必须在空白处写事实】像「本金□：」「一般债务利息□：」「行为执行□」" +
            "「交付特定物□」这类行，□只表示是否选择，原文写了金额/标的物/履行方式就必须填在 □/冒号后，" +
            "不能只点亮勾选框；申请执行事项的各子项必须逐行返回，不得合并成一行。"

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
        /** 可重复主体行：主体行 key -> 按原文顺序的各主体完整行文本数组 */
        val repeatedRows: Map<String, List<String>> = emptyMap(),
        /** 材料未提供、建议人工补填的缺口要素（参照官方批量转写引擎） */
        val missingChecklist: List<String> = emptyList(),
        /** 一句话概述本次填入 */
        val summary: String = ""
    )

    data class FillField(val key: String, val label: String, val hint: String)

    data class MergeResult(
        val draft: ElementDraft,
        val appliedKeys: List<String>,
        val skippedKeys: List<String>,
        /** 本次自动复制出的同类主体行数（第 2 个及以后的主体） */
        val duplicatedRows: Int = 0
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

    /** 从 AI 文本中截取 JSON 对象（委托全 App 统一内核） */
    fun extractJson(raw: String): String? = AiFillCore.extractJson(raw)

    /** 解析 AI 响应（委托全 App 统一内核，含平坦 map 兼容与元字段散落） */
    fun parseResponse(raw: String): AiFillResult {
        val core = AiFillCore.parseResponse(raw)
        return AiFillResult(
            caseName = core.caseName, signerName = core.signerName, signDate = core.signDate,
            values = core.values, repeatedRows = core.repeatedRows,
            missingChecklist = core.missingChecklist, summary = core.summary
        )
    }

    /** 把本引擎字段收集结果映射为通用内核字段（供统一浮层展示） */
    fun coreFields(template: SpcTemplate, draft: ElementDraft): List<AiFillCore.FillField> =
        collectFields(template).map { f ->
            AiFillCore.FillField(f.key, f.label, currentValue(template, draft, f.key), f.hint)
        }

    /** 把统一内核解析结果转为本引擎结果（供统一浮层调用 merge） */
    fun fromCore(core: AiFillCore.AiFillResult): AiFillResult = AiFillResult(
        caseName = core.caseName, signerName = core.signerName, signDate = core.signDate,
        values = core.values, repeatedRows = core.repeatedRows,
        missingChecklist = core.missingChecklist, summary = core.summary
    )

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
        (line.substringBefore('：').substringBefore(':').replace(Regex("[□☑\\s　]"), ""))
            .take(24)

    /** 一行里出现的所有「标签：」锚点：label -> 该标签冒号后的起始下标 */
    private data class LabelAnchor(val label: String, val valueStart: Int)

    /**
     * 识别同一行内的多个「标签：」锚点。
     * 官方要素式原表常把「出生日期：  年 月 日  民族：」「工作单位：  职务：  联系电话：」
     * 放在一行，若只按首个标签回填会把整段塞进末位，造成字段错位。
     */
    private fun labelAnchors(line: String): List<LabelAnchor> {
        val re = Regex("([^□☑：:\\n]{1,16})[：:]")
        return re.findAll(line).map { m ->
            LabelAnchor(
                label = m.groupValues[1].replace(Regex("[\\s　]"), "").take(16),
                valueStart = m.range.last + 1
            )
        }.toList()
    }

    /**
     * 同行多标签分段回填：以已对齐勾选状态的骨架行为基底，把 AI 同行的
     * 每个标签值填到对应锚点区间，避免「出生日期串到民族栏」这类错位。
     * @return 回填后的整行；若骨架不足 2 个标签或无法分段则返回 null（交回原逻辑）
     */
    private fun reflowInlineLabels(aiLine: String, skeletonLine: String, baseLine: String): String? {
        val anchors = labelAnchors(skeletonLine)
        if (anchors.size < 2) return null
        val aiAnchors = labelAnchors(aiLine)
        if (aiAnchors.isEmpty()) return null

        // 骨架各锚点的值区间：[valueStart, 下个 label 起点)
        val segments = anchors.mapIndexed { i, a ->
            val end = if (i + 1 < anchors.size) {
                // 下一锚点的 label 起点 = valueStart - 冒号长度(1) - label 长度
                val next = anchors[i + 1]
                next.valueStart - 1 - aiLabelLenFor(skeletonLine, next)
            } else skeletonLine.length
            a.label to (a.valueStart to maxOf(a.valueStart, end))
        }
        if (segments.all { (_, range) -> range.first >= range.second }) return null

        // 从后往前替换，避免下标偏移；用 StringBuilder 变长处理
        val buf = StringBuilder(baseLine)
        segments.sortedByDescending { it.second.first }.forEach { (label, range) ->
            val aiAnchor = aiAnchors.firstOrNull { it.label == label }
                ?: aiAnchors.firstOrNull { label.isNotBlank() && it.label.contains(label) || label.contains(it.label) }
                ?: return@forEach
            val aiValueStart = aiAnchor.valueStart
            val aiValueEnd = if (aiAnchor === aiAnchors.last()) aiLine.length else {
                val idx = aiAnchors.indexOf(aiAnchor)
                val next = aiAnchors[idx + 1]
                next.valueStart - 1 - aiLabelLenFor(aiLine, next)
            }
            val aiValue = if (aiValueStart <= aiValueEnd && aiValueEnd <= aiLine.length)
                aiLine.substring(aiValueStart, aiValueEnd).trim()
            else ""
            if (aiValue.isBlank()) return@forEach // AI 未给该标签内容 → 保留骨架占位
            // 保留骨架该区间内的 □☑（勾选状态由 alignCheckboxes 决定），
            // 仅把非勾选的文字部分替换为 AI 值。
            if (range.first <= range.second && range.second <= buf.length) {
                val skeletonSeg = skeletonLine.substring(range.first, range.second)
                val hasBox = skeletonSeg.any { it == '□' || it == '☑' }
                val newValue = if (hasBox) {
                    // 勾选行：保留骨架框结构，只补 AI 里的具体文字（金额/事项等）
                    mergeBoxSegment(skeletonSeg, aiValue)
                } else aiValue
                buf.replace(range.first, range.second, newValue)
            }
        }
        return buf.toString()
    }

    /** 锚点 label 在整行中的字符长度（valueStart 往前数 label + 冒号） */
    private fun aiLabelLenFor(line: String, anchor: LabelAnchor): Int {
        val colonPos = anchor.valueStart - 1
        if (colonPos < 0) return 0
        // 从冒号往前数，直到遇到空白/框/行首
        var p = colonPos - 1
        while (p >= 0 && !line[p].isWhitespace() && line[p] != '　' && line[p] != '□' && line[p] != '☑') p--
        return colonPos - p // label 长度 + 冒号 1
    }

    /** 勾选行分段：保留骨架里的 □/☑，仅把 AI 值中的具体内容并入 */
    private fun mergeBoxSegment(skeletonSeg: String, aiValue: String): String {
        val aiCompact = aiValue.replace(Regex("[\\s　]"), "")
        val boxes = skeletonSeg.count { it == '□' || it == '☑' }
        if (boxes == 0) return aiValue
        // AI 值已含同等数量的勾选框 → 用 AI 值（勾选状态已对齐过）
        val aiBoxes = aiValue.count { it == '□' || it == '☑' }
        if (aiBoxes == boxes) return aiValue
        // 否则保留骨架框，补上 AI 中的非框文字（如「金额：100万元」）
        val extra = aiCompact.replace(Regex("[□☑]"), "")
        return if (extra.isBlank()) skeletonSeg else skeletonSeg.trimEnd() + " " + extra
    }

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
        val skelLines = skeleton.replace("\r\n", "\n").split('\n')
        val aiHasStructure = ai.contains('□') || ai.contains('☑') ||
            skelLines.any { l -> val lab = lineLabel(l); lab.isNotBlank() && ai.contains(lab) }
        if (!aiHasStructure) {
            // 兜底：AI 只给了逐项内容（如「100万元\n80万元」）且行数与骨架一致时，按序回填，
            // 否则整行覆盖会丢掉官方骨架（申请执行事项一类的多项要素尤其常见）。
            val aiSeq = ai.split('\n').map { it.trim() }.filter { it.isNotBlank() }
            val skelCount = skelLines.count { it.isNotBlank() }
            if (skelCount >= 2 && aiSeq.size == skelCount) {
                var i = 0
                return skelLines.joinToString("\n") { skel ->
                    if (skel.isBlank()) skel
                    else {
                        val content = aiSeq.getOrNull(i++).orEmpty()
                        if (content.isBlank()) skel else skel.trimEnd() + " " + content
                    }
                }
            }
            return ai
        }

        val aiLines = ai.split('\n').map { it.trim() }.filter { it.isNotBlank() }
        val checked = alignCheckboxesToSkeleton(ai, skeleton)
        val checkedLines = checked.split('\n')

        return skelLines.mapIndexed { idx, skelLine ->
            if (skelLine.isBlank()) return@mapIndexed ""
            val checkedLine = checkedLines.getOrNull(idx) ?: skelLine
            val label = lineLabel(skelLine)
            if (label.isBlank()) return@mapIndexed checkedLine
            // 在 AI 行里找同一标签的行：优先同名，其次包含该标签
            val aiLine = aiLines.firstOrNull { lineLabel(it) == label }
                ?: aiLines.firstOrNull { it.contains(label) }
                ?: return@mapIndexed checkedLine
            // 同一行含多个「标签：」时分段回填，避免出生日期串到民族栏等错位
            reflowInlineLabels(aiLine, skelLine, checkedLine)?.let { return@mapIndexed it }
            val filled = extractFilledContent(aiLine, skelLine, label)
            if (filled.isEmpty()) return@mapIndexed checkedLine
            // 骨架已含该文字（如「代理权限：一般授权☑」）→ 勾选状态已由 alignCheckboxes 处理，不重复追加
            if (skeletonCompact(skelLine).contains(filled)) return@mapIndexed checkedLine
            // 带勾选框的行同样要写入 AI 填的具体内容（金额、事项等），
            // 不能只回写勾选状态——这是「申请执行事项」此前解析失败的根因。
            checkedLine.trimEnd() + " " + filled
        }.joinToString("\n")
    }

    /** 去掉空格、全角缩进与勾选框后的紧凑文本，用于比对骨架固定文字 */
    private fun skeletonCompact(s: String): String = s.replace(Regex("[\\s　□☑]"), "")

    /**
     * 从 AI 对应行中取出「真正填入的内容」：
     *  - AI 保留了骨架 → 去掉骨架固定文字，剩余即填入值；
     *  - AI 只写了「标签：值」→ 去掉标签与冒号；
     *  - 其余情况取冒号后内容。
     */
    private fun extractFilledContent(aiLine: String, skelLine: String, label: String): String {
        val skelCompact = skeletonCompact(skelLine)
        val aiCompact = skeletonCompact(aiLine)
        val rest = when {
            aiCompact.startsWith(skelCompact) -> aiCompact.removePrefix(skelCompact)
            label.isNotBlank() && aiCompact.startsWith(label) ->
                aiCompact.removePrefix(label).removePrefix("：").removePrefix(":")
            aiCompact.contains('：') -> aiCompact.substringAfter('：')
            aiCompact.contains(':') -> aiCompact.substringAfter(':')
            else -> ""
        }
        return rest.trim().trimStart('　').removePrefix("：").removePrefix(":").trim().take(160)
    }

    // ---------------- 同类主体行拆分 / 复制 ----------------

    /** 主体称谓前缀：与复制行标题共用 ElementEngine 的统一清单（覆盖所有当事人类型） */
    private val PARTY_NAME_WORDS = ElementEngine.PARTY_PREFIXES
    private val ORDINAL_CN = "一二三四五六七八九十"
    /** 匹配「被执行人一：」「原告二:」等：称谓 + 中文序号 + 冒号 */
    private val MERGED_PARTY_MARKER = Regex(
        "(?:${PARTY_NAME_WORDS.joinToString("|")})\\s*[$ORDINAL_CN]\\s*[：:]"
    )

    /**
     * 兜底：把一个值里「被执行人一：…；被执行人二：…」式的多主体合并文本拆成 N 份完整行文本。
     * 只做保守判断：必须出现 ≥2 个「称谓+序号+冒号」标记才拆；否则返回 null（走原逻辑）。
     *
     * 切分策略：用标记在文本中的位置切成 N 段，每段以该标记为首；对每份文本，
     * 用官方骨架把它 reflow 成完整行（保骨架/勾选框）。
     */
    fun splitMergedPartyValue(value: String, skeleton: String): List<String>? {
        val matches = MERGED_PARTY_MARKER.findAll(value).toList()
        if (matches.size < 2) return null
        // 标记前若有导语（如「名称：」），并入第一段
        val parts = mutableListOf<String>()
        val prefix = value.substring(0, matches.first().range.first).trim()
        matches.forEachIndexed { i, m ->
            val start = m.range.first
            val end = if (i + 1 < matches.size) matches[i + 1].range.first else value.length
            var seg = value.substring(start, end).trim().trimEnd('；', ';', '。', ' ')
            if (i == 0 && prefix.isNotBlank()) seg = "$prefix $seg".trim()
            parts += seg
        }
        val cleaned = parts.filter { it.isNotBlank() }
        if (cleaned.size < 2) return null
        return cleaned.map { seg ->
            if (shouldReflow(skeleton)) reflowToTemplate(seg, skeleton) else stripPartyOrdinal(seg)
        }
    }

    /** 去掉段首的「被执行人一：」序号标记，保留主体称谓（如「被执行人：贵州…公司」） */
    private fun stripPartyOrdinal(seg: String): String =
        seg.replace(Regex("^((?:${PARTY_NAME_WORDS.joinToString("|")}))\\s*[$ORDINAL_CN]\\s*[：:]\\s*"), "$1：")

    /**
     * 为 repeatedRows 的某个主体行生成复制行：第 1 项回填原行，第 2 项起生成 ExtraRow。
     */
    fun buildDuplicateExtraRows(
        template: SpcTemplate,
        sourceKey: String,
        bodyTexts: List<String>,
        now: Long = System.currentTimeMillis()
    ): List<ElementDraft.ExtraRow> {
        if (!sourceKey.startsWith(ROW_PREFIX)) return emptyList()
        val sourceId = sourceKey.removePrefix(ROW_PREFIX)
        val row = template.rows.firstOrNull { it.id == sourceId } ?: return emptyList()
        val skeleton = row.templateText
        return bodyTexts.drop(1).mapIndexed { i, text ->
            val value = if (shouldReflow(skeleton)) reflowToTemplate(text, skeleton) else stripPartyOrdinal(text.trim())
            ElementDraft.ExtraRow(
                uid = "extra_${sourceId}_ai_${now}_${i}",
                sourceRowId = sourceId,
                label = ElementEngine.nextDuplicateLabel(row.label, i),
                value = value,
                roleTag = row.roleTag
            )
        }
    }

    /** AI 自动复制行的 uid 特征（用于重填时清理旧行，避免重复叠加） */
    private fun isAiDuplicate(uid: String): Boolean = uid.contains("_ai_")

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
        val newExtras = draft.extraRows.toMutableList()
        val applied = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        var duplicated = 0

        // 归一：把 result.repeatedRows 与「values 里命中兜底模式的多主体行」合并成统一的 repeatedRows
        val allRepeated = LinkedHashMap<String, List<String>>()
        result.repeatedRows.forEach { (k, list) ->
            val cleaned = list.map { it.trim() }.filter { it.isNotBlank() }
            if (cleaned.size >= 2 && k in validKeys) allRepeated[k] = cleaned
        }
        for ((key, value) in result.values) {
            if (key !in allRepeated && key.startsWith(ROW_PREFIX)) {
                val skeleton = templateDefaultValue(template, key).orEmpty()
                splitMergedPartyValue(value.trim(), skeleton)?.let { allRepeated[key] = it }
            }
        }

        for ((key, value) in result.values) {
            // 已被判定为多主体行的 key 由下方 repeatedRows 统一处理，跳过普通回填
            if (key in allRepeated) { applied += key; continue }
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

        // 统一处理多主体行：第 1 项回填原行，第 2 项起复制成 ExtraRow（一人一行）
        for ((key, texts) in allRepeated) {
            val first = texts.first()
            val old = currentValue(template, draft, key)
            val templateDefault = templateDefaultValue(template, key)
            val isPlaceholder = old.isBlank() || old == templateDefault
            if (!overwriteExisting && !isPlaceholder && old.isNotBlank()) {
                // 原行已由用户填写：不覆盖原行，但仍复制第 2 项起的主体
            } else {
                val skeleton = templateDefaultValue(template, key).orEmpty()
                newRows[key.removePrefix(ROW_PREFIX)] =
                    if (shouldReflow(skeleton)) reflowToTemplate(first, skeleton) else stripPartyOrdinal(first.trim())
            }
            val sourceId = key.removePrefix(ROW_PREFIX)
            // 幂等：先移除本行由 AI 生成的旧复制行（重填时不叠加），保留用户手动复制的行
            newExtras.removeAll { it.sourceRowId == sourceId && isAiDuplicate(it.uid) }
            val extras = buildDuplicateExtraRows(template, key, texts)
            newExtras += extras
            duplicated += extras.size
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
            attachmentRows = newAtt,
            extraRows = newExtras
        )
        return MergeResult(merged, applied, skipped, duplicated)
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
