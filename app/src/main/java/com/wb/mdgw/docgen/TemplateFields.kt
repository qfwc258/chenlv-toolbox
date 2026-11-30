package com.wb.mdgw.docgen

import java.util.concurrent.ConcurrentHashMap

/**
 * 文书类型 ↔ 主要字段联动：从 pylaw/mb 下「数字前缀」模板里扫描预留字段，
 * 生成该类型的字段表单结构。
 *
 * 设计要点（对应需求确认项）：
 *  1a 模板为准、内置兜底：扫描到占位符时用扫描结果生成结构；扫不到（无权限 / 无模板 /
 *     模板无占位符）时返回空，由调用方回退到内置 [DefaultFields] 结构。
 *  2a 严格前缀：文件名以类型码开头，且码后不是数字——码 `1` 不会误吃 `10-xx.docx`。
 *  5  裸拼音占位符：直接复用 [DocxPlaceholders] 的扫描结果（standard + 疑似 unknown）。
 *
 * 字段的「分组 / 中文标签 / 默认值」尽量沿用内置结构：内置里出现的 key 按内置分组与顺序
 * 排列，值由 [valueOf] 注入（有效默认值）；内置里没有的 key 归到 [TEMPLATE_GROUP]。
 * 这样模板增删字段时表单自动跟随，同时保留用户熟悉的分组与默认值。
 */
object TemplateFields {

    /** 模板里出现、但内置结构没有的字段统一归入此分组 */
    const val TEMPLATE_GROUP = "模板字段"

    /**
     * 取类型 code 中的首位阿拉伯数字（v5.2.0）。
     * 例：`1`→'1'、`民事1`→'1'、`8`→'8'；无数字返回 null，由调用方回退原 code 匹配。
     */
    fun firstDigit(code: String): Char? = code.firstOrNull { it in '0'..'9' }

    /**
     * 文件名类型匹配（v5.2.0 新口径）：取 [code] 的首位阿拉伯数字，**文件名包含该数字即命中**，
     * 不再要求数字在开头 —— 数字出现在中间或末尾的模板也能纳入（Word / PDF 一视同仁）。
     *
     * - code 含数字（如 `1`）→ 文件名包含该数字即命中；
     * - code 无数字（如自定义 `A`）→ 回退用原 code 做包含匹配（忽略大小写）；
     * - code 为空 → 不命中。
     *
     * 例：code=1 时 `1-委托书.docx`/`10-委托书.docx`/`民事起诉状1.docx`/`附件1.pdf` 均命中。
     */
    fun matchesType(fileName: String, code: String): Boolean {
        if (code.isEmpty()) return false
        val digit = firstDigit(code)
        return if (digit != null) fileName.contains(digit) else fileName.contains(code, ignoreCase = true)
    }

    /** 按首位数字包含筛出某类型的模板（仅 docx 含占位符，pdf 原样复制不参与字段扫描） */
    fun pickTemplates(templates: List<DocTemplateFile>, code: String): List<DocTemplateFile> =
        templates.filter { it.isDocx && matchesType(it.fileName, code) }

    /** 模板集合签名：目录 + 类型码 + 文件名/大小/修改时间，供缓存失效 */
    fun signature(dir: String, code: String, templates: List<DocTemplateFile>): String =
        buildString {
            append(dir).append('|').append(code)
            templates.sortedBy { it.fileName }.forEach {
                append('|').append(it.fileName).append(':').append(it.file.length())
                    .append(':').append(it.file.lastModified())
            }
        }

    // 扫描结果缓存（IO 密集部分）；key = signature。空结果不缓存，授权后可重新扫描。
    private val keyCache = ConcurrentHashMap<String, List<String>>()

    fun clearCache() = keyCache.clear()

    /** 扫描某类型模板里的全部占位符 key（standard 优先、unknown 追加，去重保序） */
    fun scanKeys(
        templates: List<DocTemplateFile>,
        code: String,
        standardKeys: List<String>
    ): List<String> {
        val docx = pickTemplates(templates, code).mapNotNull { it.readBytes() }
        if (docx.isEmpty()) return emptyList()
        val scan = DocxPlaceholders.scan(docx, standardKeys)
        return (scan.standard + scan.unknown).distinct()
    }

    /** 带缓存的扫描；缓存命中直接返回，避免每次进页面重复解压 docx */
    fun scanKeysCached(
        cacheKey: String,
        templates: List<DocTemplateFile>,
        code: String,
        standardKeys: List<String>
    ): List<String> {
        keyCache[cacheKey]?.let { return it }
        val result = scanKeys(templates, code, standardKeys)
        if (result.isNotEmpty()) keyCache[cacheKey] = result
        return result
    }

    /**
     * 由扫描到的 key 列表 + 内置结构，生成该类型的字段结构（纯函数，可单测）。
     *
     * - 内置结构按分组切块：某块只要有字段命中扫描 key，就输出分组标题 + 块内注释 + 命中的字段；
     *   块内字段保持内置顺序，值由 [valueOf] 注入有效默认值。
     * - 扫描到但内置没有的 key：统一追加到 [TEMPLATE_GROUP] 分组。
     * - [scannedKeys] 为空时返回空列表（调用方据此回退内置结构）。
     */
    fun buildStructure(
        scannedKeys: List<String>,
        builtinLines: List<RuleLine>,
        valueOf: (String) -> String
    ): List<RuleLine> {
        if (scannedKeys.isEmpty()) return emptyList()
        val wanted = scannedKeys.toHashSet()

        val result = mutableListOf<RuleLine>()
        var title: String? = null
        val comments = mutableListOf<RuleLine>()
        val fields = mutableListOf<RuleLine>()

        fun reset() {
            title = null
            comments.clear()
            fields.clear()
        }

        fun flushBlock() {
            val kept = fields.filter { it.key in wanted }
            if (kept.isEmpty()) {
                reset()
                return
            }
            title?.let { result.add(RuleLine.group(it)) }
            result.addAll(comments)
            kept.forEach { result.add(it.copy(value = valueOf(it.key))) }
            reset()
        }

        builtinLines.forEach { line ->
            when {
                line.isGroup -> {
                    flushBlock()
                    title = line.text
                }
                line.isComment -> comments.add(line)
                line.isField -> fields.add(line)
                // 空行由分组逻辑重建，忽略
            }
        }
        flushBlock()

        // 内置结构没有的 key（模板预留的新字段）——按扫描顺序归入模板字段分组
        val builtinKeys = builtinLines.filter { it.isField }.map { it.key }.toSet()
        val extras = scannedKeys.distinct().filter { it !in builtinKeys }
        if (extras.isNotEmpty()) {
            if (result.isNotEmpty() && result.last().type != RuleLine.TYPE_BLANK) {
                result.add(RuleLine.blank())
            }
            result.add(RuleLine.group(TEMPLATE_GROUP))
            extras.forEach { result.add(RuleLine.field(it, valueOf(it))) }
        }
        return result
    }

    /**
     * 从结构快照恢复：以用户已调整的结构为准，只把模板新扫出的 key 追加到 [TEMPLATE_GROUP] 末尾。
     *
     * 不重排、不改写已有字段的分组 / 顺序 / 显示名 / 值——保证「切到别的类型再切回来」时
     * 自定义字段与排序不丢；同时模板后来新增的预留字段仍能补进表单。
     * [scannedKeys] 里已存在于 [base] 的 key 一律跳过（值也保留快照里的，不用默认值覆盖）。
     */
    fun restoreSnapshot(
        base: List<RuleLine>,
        scannedKeys: List<String>,
        valueOf: (String) -> String
    ): List<RuleLine> {
        val existing = base.filter { it.isField }.map { it.key }.toSet()
        val extras = scannedKeys.distinct().filter { it !in existing }
        if (extras.isEmpty()) return base

        val result = base.toMutableList()
        if (result.isNotEmpty() && result.last().type != RuleLine.TYPE_BLANK) {
            result.add(RuleLine.blank())
        }
        val gIdx = result.indexOfFirst { it.isGroup && it.text == TEMPLATE_GROUP }
        if (gIdx < 0) {
            result.add(RuleLine.group(TEMPLATE_GROUP))
            extras.forEach { result.add(RuleLine.field(it, valueOf(it))) }
            return result
        }
        // 已有「模板字段」分组：插到该分组末尾（下一个分组标题之前）
        var end = result.size
        for (i in gIdx + 1 until result.size) {
            if (result[i].isGroup) {
                end = i
                break
            }
        }
        while (end > gIdx + 1 && result[end - 1].type == RuleLine.TYPE_BLANK) end--
        extras.forEachIndexed { offset, key ->
            result.add(end + offset, RuleLine.field(key, valueOf(key)))
        }
        return result
    }

    /**
     * 类型切换时的字段决策（纯函数，可单测）。v5.2.0 起字段集合**严格等于模板扫描到的占位符**：
     *  - 模板占位符（字母 / 字母+数字）是唯一字段来源；内置结构、历史快照里模板没有的 key 一律剔除；
     *  - [restored] 快照只按 key 提供「已填值 + 中文别名」，不决定字段集合与结构；
     *  - 扫描不到占位符（无模板 / 无权限 / 模板无占位符）→ 返回空列表 + source="empty"，
     *    由 UI 提示「未扫到模板占位符」，不再回退内置全套（v5.2.0 变更）。
     *
     * 结构沿用内置分组 / 注释 / 顺序：扫描到的 key 在内置里出现过就用其分组和默认值，
     * 否则归入 [TEMPLATE_GROUP]；空分组连带删除。各类型各自按 key 取自己的快照值，天然不串内容。
     *
     * @return Pair(字段结构, source)：source ∈ {"snapshot", "template", "empty"}
     */
    fun resolveForType(
        restored: List<RuleLine>?,
        scannedKeys: List<String>,
        builtinLines: List<RuleLine>,
        valueOf: (String) -> String
    ): Pair<List<RuleLine>, String> {
        if (scannedKeys.isEmpty()) return emptyList<RuleLine>() to "empty"

        // 快照按 key 建索引：只取其中的值与别名，绝不作为字段集合来源
        val snapshotByKey = restored.orEmpty().filter { it.isField }.associateBy { it.key }
        val valueWithSnapshot: (String) -> String = { key ->
            snapshotByKey[key]?.value?.takeIf { it.isNotBlank() } ?: valueOf(key)
        }
        val aliasWithSnapshot: (String) -> String = { key ->
            snapshotByKey[key]?.alias.orEmpty()
        }
        val source = if (snapshotByKey.isEmpty()) "template" else "snapshot"
        val built = buildStructure(scannedKeys, builtinLines, valueWithSnapshot)
        // 后处理：把快照里的中文别名按 key 贴回去（buildStructure 只负责结构 / 值）
        val withAlias = built.map { line ->
            if (line.isField) line.copy(alias = aliasWithSnapshot(line.key)) else line
        }
        return withAlias to source
    }
}
