package com.wb.mdgw.docgen

import com.wb.mdgw.UI_TOUCH_TARGET

import com.wb.mdgw.aifill.AiFillCore
import com.wb.mdgw.UI_SPACE_MD

import com.wb.mdgw.UI_SPACE_CARD

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.LinearScale
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wb.mdgw.BrandTokens
import com.wb.mdgw.FileUtils
import com.wb.mdgw.SettingsStore
import com.wb.mdgw.cases.CasePartyPickerDialog
import com.wb.mdgw.cases.CaseProfileStore
import com.wb.mdgw.cases.applyProfileToFieldDoc
import com.wb.mdgw.UI_BTN_RADIUS
import com.wb.mdgw.UI_PRIMARY_BUTTON_HEIGHT
import com.wb.mdgw.UI_RADIUS_LG
import com.wb.mdgw.UI_RADIUS_MD
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 分组后的 UI 小节（title 为 null 表示首个分组之前的散字段）；每项携带全局行索引以保证 key 唯一 */
private data class Section(val title: String?, val items: List<Pair<Int, RuleLine>>)

private fun buildSections(lines: List<RuleLine>): List<Section> {
    val result = mutableListOf<Section>()
    var items = mutableListOf<Pair<Int, RuleLine>>()
    var title: String? = null
    fun flush() {
        if (items.isNotEmpty()) result.add(Section(title, items))
        items = mutableListOf()
    }
    lines.forEachIndexed { idx, line ->
        when {
            line.isGroup -> { flush(); title = line.text }
            line.isField || line.isComment -> items.add(idx to line)
        }
    }
    flush()
    return result
}

/** 分组内的渲染项：普通字段 / 注释，或成组的办案过程三元组 */
private sealed class FieldRender {
    data class Single(val index: Int, val line: RuleLine) : FieldRender()
    data class Process(
        val number: Int,
        val time: Pair<Int, RuleLine>?,
        val way: Pair<Int, RuleLine>?,
        val content: Pair<Int, RuleLine>?
    ) : FieldRender()
}

/** 把分组内平铺字段转换为渲染项；办案过程（gcsj/gcfs/gcnr）按序号聚合成组 */
private fun toFieldRender(items: List<Pair<Int, RuleLine>>): List<FieldRender> {
    val hasProcess = items.any { (_, l) ->
        l.isField && FieldLabels.baseKey(l.key) in FieldLabels.REPEATABLE_BASE
    }
    if (!hasProcess) return items.map { (idx, l) -> FieldRender.Single(idx, l) }

    val result = mutableListOf<FieldRender>()
    val groups = sortedMapOf<Int, MutableMap<String, Pair<Int, RuleLine>>>()
    fun flush() {
        groups.forEach { (n, m) ->
            result.add(FieldRender.Process(n, m["gcsj"], m["gcfs"], m["gcnr"]))
        }
        groups.clear()
    }
    for (entry in items) {
        val (idx, l) = entry
        if (l.isField) {
            val base = FieldLabels.baseKey(l.key)
            if (base in FieldLabels.REPEATABLE_BASE) {
                val num = l.key.removePrefix(base).toIntOrNull()
                if (num != null) {
                    groups.getOrPut(num) { mutableMapOf() }[base] = idx to l
                    continue
                }
            }
        }
        flush()
        result.add(FieldRender.Single(idx, l))
    }
    flush()
    return result
}

private val KEY_REGEX = Regex("^[A-Za-z][A-Za-z0-9]*$")

/** 选择 shared_text.txt 时放宽 MIME：部分文件管理器把 .txt 报成 application/octet-stream */
private val TEXT_FILE_MIMES = arrayOf("text/plain", "text/*", "*/*")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DocGenScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var templateDir by remember { mutableStateOf(SettingsStore.docgenTemplateDir(context)) }
    var hasAccess by remember { mutableStateOf(DocTemplateDir.hasAccess(context)) }
    var templates by remember { mutableStateOf(emptyList<DocTemplateFile>()) }
    // 字段结构（原「案件类型」）仍在后台使用，但不再单独让用户选一次
    var caseTypes by remember { mutableStateOf(CaseTypeStore.load(context)) }
    // 统一「类型」：单选，code 既决定生成时筛选哪些模板，也决定字段表单用哪套默认结构
    var typeList by remember { mutableStateOf(DocTypeStore.load(context)) }
    var selectedType by remember { mutableStateOf(DocTypeStore.currentCode(context, typeList)) }
    var caseTypeId by remember {
        mutableStateOf(
            DocTypeStore.selectedCaseTypeId(typeList, selectedType)
                .takeIf { id -> id.isNotBlank() && caseTypes.any { it.id == id } }
                ?: SettingsStore.docgenCaseType(context)?.takeIf { id -> caseTypes.any { it.id == id } }
                ?: CaseTypeStore.DEFAULT_ID
        )
    }
    val initialDoc = remember { FieldRuleStore.loadOrDefault(context, caseTypeId, selectedType) }
    var lines by remember { mutableStateOf(initialDoc.lines) }
    /** v5.2.0：由 AI 填入的字段 key（纯元数据，带角标）；手动编辑对应字段时自动清除 */
    var aiFilledKeys by remember { mutableStateOf(initialDoc.aiFilledKeys) }
    var aiFilledAt by remember { mutableStateOf(initialDoc.aiFilledAt) }
    var keyword by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var collapsed by remember { mutableStateOf(emptySet<String>()) }
    var busy by remember { mutableStateOf(false) }
    var output by remember { mutableStateOf<GenOutput?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showTypeManage by remember { mutableStateOf(false) }
    var addDialogGroup by remember { mutableStateOf<String?>(null) }
    var editIndex by remember { mutableStateOf(-1) }
    var showTemplateList by remember { mutableStateOf(false) }
    var showTemplateCard by remember { mutableStateOf(false) }
    /** 待确认的破坏性操作："clear" = 清空所有值，"reset" = 重置为默认结构 */
    var pendingDestructive by remember { mutableStateOf<String?>(null) }

    val defaults = remember(caseTypeId) { DefaultFields.lines(context, caseTypeId) }
    // 归类 / 模板扫描用「全部类型的 key 并集」：刑事模板的占位符在民事表单里也该识别为标准字段
    val standardKeys = remember(caseTypes) { DefaultFields.allKeys(context, caseTypes.map { it.id }) }
    // 默认值按「文书类型码」分开存，调查 / 诉讼 / 执行等无专属结构的类型也各自独立
    var userDefaults by remember { mutableStateOf(DefaultValueStore.load(context, selectedType)) }
    var showDefaultManage by remember { mutableStateOf(false) }
    /** 「复制当前内容到其他类型」弹窗 */
    var showCopyTo by remember { mutableStateOf(false) }
    /** 当前主要字段来源：template=按该类型模板预留字段生成；builtin=模板不可用时回退内置结构 */
    var fieldSource by remember { mutableStateOf("builtin") }

    // 分组管理弹窗状态
    var groupMenuFor by remember { mutableStateOf<String?>(null) }
    var renameGroupFor by remember { mutableStateOf<String?>(null) }
    var deleteGroupFor by remember { mutableStateOf<String?>(null) }
    var newGroupAfter by remember { mutableStateOf<String?>(null) }
    var showNewGroup by remember { mutableStateOf(false) }
    // AI 填表浮层（两种模式：粘贴文书拆解 / 外部模型）
    var showAiFill by remember { mutableStateOf(false) }
    // 外部模型 JSON 自动联动类型：等目标类型表单重组完成后再执行填入，避免写进旧结构
    var pendingTypeApply by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showBatch by remember { mutableStateOf(false) }
    var showCasePicker by remember { mutableStateOf(false) }

    /** 保存类型列表；当前选中项被删掉时落到第一项，并清理被删类型码的默认值 */
    fun persistTypeList(newList: List<DocTypeItem>) {
        val keptCodes = newList.map { it.code }.toSet()
        typeList.filter { it.code !in keptCodes }.forEach { removed ->
            DefaultValueStore.remove(context, removed.code)
            TypeStructureStore.clear(context, removed.code)
        }
        typeList = newList
        DocTypeStore.save(context, newList)
        if (newList.none { it.code == selectedType }) {
            selectedType = newList.first().code
            SettingsStore.saveDocgenSelectedType(context, selectedType)
        }
    }

    fun rescan() {
        hasAccess = DocTemplateDir.hasAccess(context)
        templates = if (hasAccess) DocTemplateDir.scan(templateDir) else emptyList()
        TemplateFields.clearCache() // 目录/文件可能已变，清空扫描缓存
        // 未授权 / 空目录时自动展开，引导用户处理；正常情况下保持折叠
        if (!hasAccess || templates.isEmpty()) showTemplateCard = true
    }

    /** 当前选中类型绑定的内置结构 id；无专属结构的类型沿用当前表单结构 */
    fun structIdOf(code: String): String {
        val item = typeList.firstOrNull { it.code == code } ?: return caseTypeId
        val bound = item.caseTypeId
        return bound.takeIf { it.isNotBlank() && caseTypes.any { c -> c.id == it } } ?: caseTypeId
    }

    /**
     * 落盘当前表单：全局镜像（导出 / 兼容用）+ 当前类型快照。
     *
     * 快照是该类型「结构 + 已填内容」的权威来源，随每次编辑实时写入——
     * 否则填完不切类型就退出时快照落后，下次进入会被旧快照覆盖导致内容丢失。
     */
    fun persistLines(newLines: List<RuleLine>, linkEntrust: Boolean = true) {
        // 民事法援：案由变化（手动编辑 / 档案带入 / 导入 / 重置等）时联动委托项目（劳动→六，其余→三）。
        // 切换类型时 linkEntrust=false——彼时 caseTypeId 仍是旧类型，且目标类型自带正确委托项目默认值。
        val finalLines = if (linkEntrust) {
            DocGenFieldRules.applyEntrustLink(lines, newLines, caseTypeId)
        } else newLines
        lines = finalLines
        val doc = FieldDoc(finalLines, System.currentTimeMillis(), aiFilledKeys, aiFilledAt)
        FieldRuleStore.save(context, doc)
        TypeStructureStore.save(context, selectedType, doc)
    }

    /**
     * AI 填表专用落盘：写入字段值的同时记录「哪些 key 由 AI 生成」。
     * 不覆盖用户手动填过的值由引擎 merge 保证；这里只同步角标元数据。
     * AI 可能改写案由，故同样做委托项目联动。
     */
    fun persistAiFill(newLines: List<RuleLine>, aiKeys: Set<String>) {
        val finalLines = DocGenFieldRules.applyEntrustLink(lines, newLines, caseTypeId)
        lines = finalLines
        aiFilledKeys = aiKeys.toSet()
        aiFilledAt = System.currentTimeMillis()
        val doc = FieldDoc(finalLines, aiFilledAt, aiFilledKeys, aiFilledAt)
        FieldRuleStore.save(context, doc)
        TypeStructureStore.save(context, selectedType, doc)
    }

    fun updateValue(index: Int, value: String) {
        val newLines = lines.toMutableList()
        val key = newLines[index].key
        newLines[index] = newLines[index].copy(value = value)
        // 手动改了这个字段 → 去掉 AI 角标（值以此为准）
        if (key in aiFilledKeys) aiFilledKeys = aiFilledKeys - key
        persistLines(newLines)
    }

    fun deleteField(index: Int) {
        val newLines = lines.toMutableList()
        newLines.removeAt(index)
        persistLines(newLines)
    }

    /** 同分组内上移/下移字段；移动后退出编辑态（全局索引已变化） */
    fun moveField(index: Int, up: Boolean) {
        if (!DefaultFields.canMoveField(lines, index, up)) return
        persistLines(DefaultFields.moveField(lines, index, up))
        editIndex = -1
    }

    fun addField(key: String, value: String, alias: String = "", targetGroup: String? = null) {
        // 新增字段时若未指定值，自动带出该字段在当前类型下的有效默认值（用户自定义 → 内置 → 空）
        val v = value.ifBlank { DefaultFields.effectiveDefault(context, key, userDefaults, caseTypeId) }
        var nl = DefaultFields.insertField(lines, key, v, defaults, alias)
        // 用户指定目标分组：插入后移动到该分组
        if (targetGroup != null) {
            val idx = nl.indexOfFirst { it.isField && it.key == key.trim() }
            if (idx >= 0 && DefaultFields.groupOfField(nl, idx) != targetGroup) {
                nl = DefaultFields.moveFieldToGroup(nl, idx, targetGroup)
            }
        }
        persistLines(nl)
    }

    /** 一组办案过程（gcsj/gcfs/gcnr）的初始值 */
    fun processValues(number: Int): Map<String, String> =
        listOf("gcsj", "gcfs", "gcnr").associate { base ->
            val key = "$base$number"
            key to DefaultFields.effectiveDefault(context, key, userDefaults, caseTypeId)
        }

    /** 现有办案过程的最大序号 + 1 */
    fun nextProcessNumber(): Int {
        val max = lines
            .filter { it.isField && FieldLabels.baseKey(it.key) in FieldLabels.REPEATABLE_BASE }
            .mapNotNull { l -> l.key.removePrefix(FieldLabels.baseKey(l.key)).toIntOrNull() }
            .maxOrNull() ?: 0
        return max + 1
    }

    /** 追加下一序号的办案过程三元组 */
    fun addProcess() {
        val n = nextProcessNumber()
        persistLines(DefaultFields.insertProcessGroup(lines, n, processValues(n)))
    }

    /** 补回某序号缺失的过程字段（缺失位置点击输入框时调用） */
    fun ensureProcess(number: Int) {
        persistLines(DefaultFields.insertProcessGroup(lines, number, processValues(number)))
    }

    /** 整组删除某序号的办案过程 */
    fun deleteProcess(number: Int) {
        val keys = listOf("gcsj", "gcfs", "gcnr").map { "$it$number" }.toSet()
        persistLines(lines.filterNot { it.isField && it.key in keys })
    }

    /** 把某字段当前值存为该字段（默认值有效 key）在当前文书类型码下的默认值 */
    fun setFieldDefault(key: String, value: String) {
        DefaultValueStore.set(context, selectedType, FieldLabels.defaultKey(key), value)
        userDefaults = DefaultValueStore.load(context, selectedType)
    }

    /** 清空所有值：会覆盖当前规则，先留一份备份 */
    fun doClearValues() {
        FieldRuleStore.backupCurrent(context)
        aiFilledKeys = emptySet()
        aiFilledAt = 0L
        persistLines(lines.map { if (it.isField) it.copy(value = "") else it })
        scope.launch { snackbar.showSnackbar("已清空所有字段值（可用「恢复上一次备份」找回）") }
    }

    /** 重置为当前类型默认结构：按模板预留字段（无模板则内置）重建，字段值回到默认值，先留备份 */
    fun doResetStructure() {
        val code = selectedType
        val typeLabel = typeList.firstOrNull { it.code == code }?.label ?: code
        val structId = structIdOf(code)
        val snapshotTemplates = templates
        val snapshotAccess = hasAccess
        val snapshotDir = templateDir
        val snapshotStandardKeys = standardKeys
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                FieldRuleStore.backupCurrent(context)
                // 重置后结构以模板为准，旧快照必须清掉，否则下次切回又恢复成自定义结构
                TypeStructureStore.clear(context, code)
                val overrides = DefaultValueStore.load(context, code)
                val cacheKey = TemplateFields.signature(snapshotDir, code, snapshotTemplates)
                val scanned = if (snapshotAccess) {
                    TemplateFields.scanKeysCached(cacheKey, snapshotTemplates, code, snapshotStandardKeys)
                } else emptyList()
                val builtin = DefaultFields.lines(context, structId)
                val valueOf: (String) -> String = { key ->
                    DefaultFields.effectiveDefault(context, key, overrides, structId)
                }
                // v5.2.0：重置后字段集合严格 = 模板占位符；扫不到则留空（与常规入口同口径）
                val (fresh, _) = TemplateFields.resolveForType(null, scanned, builtin, valueOf)
                val doc = FieldDoc(fresh)
                TypeStructureStore.save(context, code, doc)
                doc to scanned.isNotEmpty()
            }
            val (doc, fromTemplate) = result
            aiFilledKeys = emptySet()
            aiFilledAt = 0L
            persistLines(doc.lines)
            fieldSource = if (fromTemplate) "template" else "empty"
            collapsed = emptySet()
            snackbar.showSnackbar(
                "已重置「$typeLabel」的${if (fromTemplate) "模板预留字段" else "内置"}结构，已填内容一并清除（可用「恢复上一次备份」找回）"
            )
        }
    }

    /** 恢复最近一次破坏性操作前的备份 */
    fun doRestoreBackup() {
        scope.launch {
            val doc = withContext(Dispatchers.IO) { FieldRuleStore.restoreLatestBackup(context) }
            if (doc == null) {
                snackbar.showSnackbar("没有可恢复的备份")
            } else {
                // 走 persistLines 同步写入当前类型快照，恢复后切类型不丢
                aiFilledKeys = doc.aiFilledKeys
                aiFilledAt = doc.aiFilledAt
                persistLines(doc.lines)
                collapsed = emptySet()
                snackbar.showSnackbar("已恢复到上一次清空 / 重置之前")
            }
        }
    }

    /**
     * 加载某类型的「主要字段」——各类型各自独立，互不串内容：
     *  - 切走前把旧类型当前内容存进旧类型快照（编辑时已实时写，这里兜底补一次）；
     *  - 切回时优先恢复该类型快照（结构 + 已填值都在里面），模板新增字段补到末尾；
     *  - 目标类型无快照且是首次进入（不是从别的类型切过来）→ 生成该类型的干净表单，
     *    绝不把上一个类型填的内容并进来（[DefaultFields.mergeStructure] 不再用于切换）；
     *  - 老升级用户：当前类型无快照但全局镜像有内容时，先迁移为它的初始快照，避免丢数据。
     */
    fun rebuildFieldsForType(
        code: String,
        announce: Boolean,
        previousCode: String = selectedType,
        forceFromTemplate: Boolean = false,
        /** 表单重建完成后回调（外部模型 JSON 自动联动类型时用，确保填入目标表格） */
        onDone: (() -> Unit)? = null
    ) {
        val label = typeList.firstOrNull { it.code == code }?.label ?: code
        // 在切协程前快照当前状态，避免扫描期间用户编辑造成读到的 lines / 默认值错位
        val baseLines = lines
        val baseAiKeys = aiFilledKeys
        val baseAiAt = aiFilledAt
        val snapshotTemplates = templates
        val snapshotAccess = hasAccess
        val snapshotDir = templateDir
        val snapshotStandardKeys = standardKeys
        val structId = structIdOf(code)

        data class Built(val lines: List<RuleLine>, val source: String,
                         val overrides: Map<String, String>, val aiKeys: Set<String>, val aiAt: Long)

        scope.launch {
            val built = withContext(Dispatchers.IO) {
                // 切走前留存旧类型当前内容（兜底；编辑时 persistLines 已实时写过）
                if (!forceFromTemplate && previousCode != code && baseLines.isNotEmpty()) {
                    TypeStructureStore.save(context, previousCode,
                        FieldDoc(baseLines, aiFilledKeys = baseAiKeys, aiFilledAt = baseAiAt))
                }
                if (forceFromTemplate) TypeStructureStore.clear(context, code)

                val overrides = DefaultValueStore.load(context, code)
                val restoredDoc = if (!forceFromTemplate) TypeStructureStore.load(context, code) else null
                var restored = restoredDoc?.lines
                var restoredAiKeys = restoredDoc?.aiFilledKeys.orEmpty()
                var restoredAiAt = restoredDoc?.aiFilledAt ?: 0L

                // 老数据迁移：首次进入某类型（非跨类型切换）且无快照，把全局镜像内容归到该类型。
                // 关键条件 previousCode == code——切换场景下 baseLines 是上一个类型的内容，绝不能迁移。
                if (restored.isNullOrEmpty() && previousCode == code && baseLines.isNotEmpty()) {
                    TypeStructureStore.save(context, code,
                        FieldDoc(baseLines, aiFilledKeys = baseAiKeys, aiFilledAt = baseAiAt))
                    restored = baseLines
                    restoredAiKeys = baseAiKeys
                    restoredAiAt = baseAiAt
                }

                val cacheKey = TemplateFields.signature(snapshotDir, code, snapshotTemplates)
                val scanned = if (snapshotAccess) {
                    TemplateFields.scanKeysCached(cacheKey, snapshotTemplates, code, snapshotStandardKeys)
                } else emptyList()
                val builtin = DefaultFields.lines(context, structId)
                val valueOf: (String) -> String = { key ->
                    DefaultFields.effectiveDefault(context, key, overrides, structId)
                }
                // 决策交给纯函数：有快照恢复该类型内容，无快照生成干净表单，绝不并入其他类型
                val (finalLines, source) = TemplateFields.resolveForType(restored, scanned, builtin, valueOf)
                // AI 角标只保留最终字段集合里仍存在的 key（模板占位符可能已变化）
                val presentKeys = finalLines.filter { it.isField }.map { it.key }.toSet()
                Built(finalLines, source, overrides, restoredAiKeys intersect presentKeys, restoredAiAt)
            }
            val (finalLines, source, overrides, finalAiKeys, finalAiAt) = built
            // persistLines 实时写「当前类型」快照（此时 selectedType 已 == code），无需在此重复落盘
            aiFilledKeys = finalAiKeys
            aiFilledAt = finalAiAt
            // 切换类型不走联动：此刻 caseTypeId 仍是旧类型，目标结构自带正确默认值
            persistLines(finalLines, linkEntrust = false)
            caseTypeId = structId
            SettingsStore.saveDocgenCaseType(context, structId)
            userDefaults = overrides
            fieldSource = source
            collapsed = emptySet()
            if (announce) {
                snackbar.showSnackbar(
                    when (source) {
                        "snapshot" -> "已回到「$label」：按模板占位符重建字段，已填内容已归位"
                        "template" -> "已按「$label」模板占位符生成表单（未带入其他类型内容）"
                        else -> "「$label」未扫到模板占位符，请检查 /sdcard/pylaw/mb 目录"
                    }
                )
            }
            // 表单已切到目标类型且重建完成，浮层此刻再把 JSON 值填入才不会写错表格
            onDone?.invoke()
        }
    }

    /** 选择统一「类型」：记住 code 用于生成筛选；切走前存旧类型快照，切回时恢复该类型自定义结构 */
    fun switchGenType(code: String, onDone: (() -> Unit)? = null) {
        if (typeList.none { it.code == code }) { onDone?.invoke(); return }
        val previous = selectedType
        if (previous == code) { onDone?.invoke(); return }
        selectedType = code
        SettingsStore.saveDocgenSelectedType(context, code)
        // 切换类型静默处理：字段与已填内容各自保留，无需 toast 打断操作
        // onDone 先挂起：等目标类型表单重组完成（DocGenAiFillSheet 拿到新 doc）后再填入
        rebuildFieldsForType(
            code, announce = false, previousCode = previous,
            onDone = if (onDone != null) { { pendingTypeApply = onDone } } else null
        )
    }

    LaunchedEffect(Unit) {
        // 首次进入时把「旧多选 / 旧案件类型」迁移出来的单选结果正式落盘
        SettingsStore.saveDocgenSelectedType(context, selectedType)
        rescan()
        // 首屏按当前类型的模板预留字段联动一次（静默：无模板时回退内置结构）
        rebuildFieldsForType(selectedType, announce = false)
    }

    // 外部模型 JSON 联动类型：在目标类型表单重组完成后执行填入
    LaunchedEffect(pendingTypeApply) {
        val action = pendingTypeApply ?: return@LaunchedEffect
        pendingTypeApply = null
        action()
    }

    // ---------- 快捷入口：剪贴板 JSON 一键解析填入（无需浮层） ----------
    // 可识别候选：只含绑定了字段结构的类型（内置 1/5/8/9）
    val quickCandidates = remember(typeList, caseTypes) {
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

    /** 把解析结果按当前 lines 合并落盘（覆盖已填，与浮层外部模式一致） */
    fun applyQuickFill(p: AiFillCore.AiFillResult, notice: String = "") {
        val merged = DocGenAiFillEngine.merge(FieldDoc(lines), DocGenAiFillEngine.fromCore(p), overwriteExisting = true)
        persistAiFill(merged.lines, merged.appliedKeys.toSet())
        val msg = "已填入 ${merged.appliedKeys.size} 项" +
            if (notice.isNotBlank()) "；$notice" else if (merged.skippedKeys.isNotEmpty()) "（已跳过 ${merged.skippedKeys.size} 项非本表字段）" else ""
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
    }

    /** 快捷按钮点击：从剪贴板读 JSON → 解析 → 自动识别类型 → 填入，全程无浮层 */
    fun quickFillFromClipboard() {
        val text = try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        } catch (_: Exception) { "" }
        if (text.isBlank()) {
            Toast.makeText(context, "剪贴板没有文本，请先复制 JSON", Toast.LENGTH_SHORT).show()
            return
        }
        val p = AiFillCore.parseResponse(text)
        if (!p.hasValues && p.caseName.isBlank()) {
            Toast.makeText(context, "未能从剪贴板解析出字段，请确认复制的是完整 JSON", Toast.LENGTH_SHORT).show()
            return
        }
        // 识别目标类型
        val resolved = if (quickCandidates.isEmpty()) null else DocGenTypeResolver.resolve(
            docType = p.docType,
            jsonValues = p.values,
            candidates = quickCandidates,
            currentCode = selectedType
        )
        if (resolved != null && resolved.shouldSwitch) {
            val label = quickCandidates.firstOrNull { it.code == resolved.code }?.label ?: resolved.code
            // 先切类型，等目标表单重组完成后（onDone 走 pendingTypeApply，重组后触发）再填入
            switchGenType(resolved.code) { applyQuickFill(p, "已识别为「$label」（${resolved.reason}）") }
            Toast.makeText(context, "已识别为「$label」，正在切换表格并填入（${resolved.reason}）", Toast.LENGTH_SHORT).show()
        } else {
            applyQuickFill(p)
        }
    }

    // ---------- 分组管理 ----------
    fun doRenameGroup(old: String, new: String) {
        val nl = DefaultFields.renameGroup(lines, old, new)
        if (nl !== lines) {
            persistLines(nl)
            collapsed = collapsed.map { if (it == old) new.trim() else it }.toSet()
            scope.launch { snackbar.showSnackbar("已重命名分组") }
        }
    }

    fun doAddGroup(title: String, after: String?) {
        val nl = DefaultFields.addGroup(lines, title, after)
        if (nl !== lines) {
            persistLines(nl)
            // 新建分组默认展开
            collapsed = collapsed - title.trim()
            scope.launch { snackbar.showSnackbar("已新增分组") }
        }
    }

    fun doDeleteGroup(title: String, deleteFields: Boolean) {
        persistLines(DefaultFields.deleteGroup(lines, title, deleteFields))
        collapsed = collapsed - title
        scope.launch {
            snackbar.showSnackbar(if (deleteFields) "已删除分组及字段" else "已删除分组，字段已保留")
        }
    }

    fun updateField(index: Int, newKey: String, newValue: String, newAlias: String) {
        val old = lines.getOrNull(index) ?: return
        if (!old.isField) return
        val key = newKey.trim()
        if (!KEY_REGEX.matches(key)) return
        val duplicate = lines.withIndex().any { (i, l) -> i != index && l.isField && l.key == key }
        if (duplicate) return
        persistLines(lines.toMutableList().also {
            it[index] = old.copy(key = key, value = newValue, alias = newAlias.trim())
        })
    }

    // Android 11+：跳「所有文件访问」设置页，返回后重扫
    val manageStorageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { rescan() }

    // Android 10 及以下：申请读存储权限
    val readPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { rescan() }

    fun requestStorageAccess() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:" + context.packageName)
            }
            runCatching { manageStorageLauncher.launch(intent) }.onFailure {
                manageStorageLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            readPermLauncher.launch(android.Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    // 导入 shared_text.txt：把已保存的字段与值回填到当前表单的对应字段
    // （保留当前分组 / 显示名 / 顺序，不整份替换结构）
    val sharedTextImporter = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) scope.launch {
            // readText 读取失败会抛异常，这里转成可空结果，避免异常逃逸出协程
            val text = withContext(Dispatchers.IO) {
                runCatching { FileUtils.readText(context, uri) }.getOrNull()
            }
            val imported = text?.let { SharedTextParser.parse(it) }
            if (imported == null || imported.none { it.isField }) {
                snackbar.showSnackbar("读取 shared_text.txt 失败，或文件里没有 key::value 字段")
            } else {
                // 覆盖已有值属于破坏性操作：先留备份，可用「恢复上一次备份」找回
                withContext(Dispatchers.IO) { FieldRuleStore.backupCurrent(context) }
                val merged = DefaultFields.mergeImportedValues(lines, imported, defaults)
                persistLines(merged.lines)
                // 补回的字段可能落在折叠的分组里，展开保证导入结果立刻可见
                collapsed = emptySet()
                snackbar.showSnackbar(
                    "已导入 shared_text.txt：回填 ${merged.updated} 个字段值、补回 ${merged.added} 个字段"
                )
            }
        }
    }

    // 兼容旧行为：按文件整份重建字段结构（分组 / 注释 / 顺序以文件为准）
    val structureImporter = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { FileUtils.readText(context, uri) }.getOrNull()
            }
            if (text != null) {
                withContext(Dispatchers.IO) { FieldRuleStore.backupCurrent(context) }
                persistLines(SharedTextParser.parse(text))
                collapsed = emptySet()
                snackbar.showSnackbar("已按文件重建字段结构，原结构可用「恢复上一次备份」找回")
            } else {
                snackbar.showSnackbar("读取规则文件失败")
            }
        }
    }

    // 导出规则文本：直接写入案件文件夹（与生成文书同目录，目录名由 委托人_阶段 自动生成）
    fun exportRules() {
        val caseDir = DocGenEngine.caseDirName(FieldDoc(lines))
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = SharedTextParser.export(FieldDoc(lines)).toByteArray(Charsets.UTF_8)
                    FileUtils.saveToDownloadsInDir(context, caseDir, "shared_text.txt", bytes, "text/plain")
                }.getOrNull()
            }
            if (saved != null) {
                snackbar.showSnackbar("已导出：下载/陈律文档/$caseDir/shared_text.txt")
            } else {
                snackbar.showSnackbar("导出失败，请检查存储权限")
            }
        }
    }

    fun doGenerate() {
        if (!hasAccess) {
            scope.launch { snackbar.showSnackbar("请先授予存储权限以读取模板目录") }
            return
        }
        val tpl = DocTemplateDir.scan(templateDir)
        if (tpl.isEmpty()) {
            scope.launch { snackbar.showSnackbar("模板目录为空或不存在：$templateDir") }
            return
        }
        scope.launch {
            busy = true
            val out = withContext(Dispatchers.IO) {
                // 统一类型只能择一：只生成文件名包含该 code 的模板，不再有「全部」多选态
                DocGenEngine.generate(context, setOf(selectedType), FieldDoc(lines), tpl)
            }
            busy = false
            if (out.results.isEmpty()) {
                snackbar.showSnackbar("没有符合所选类型的模板")
            } else {
                output = out
            }
        }
    }

    Scaffold(
        containerColor = com.wb.mdgw.BrandTokens.BrandPaper,
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text(
                            "生成文书",
                            style = com.wb.mdgw.BrandTokens.BrandTopBarTitleStyle.copy(fontSize = BrandTokens.TYPE_TITLE_SP.sp)
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    },
                    actions = {
                        IconButton(onClick = { showCasePicker = true }) {
                            Icon(Icons.Default.Person, contentDescription = "从案件档案带入")
                        }
                        IconButton(onClick = { showBatch = true }) {
                            Icon(Icons.Default.LinearScale, contentDescription = "批量生成")
                        }
                        IconButton(onClick = { showAiFill = true }) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = "AI 填表")
                        }
                    },
                    colors = com.wb.mdgw.BrandTokens.BrandTopAppBarColors
                )
                HorizontalDivider(
                    color = com.wb.mdgw.BrandTokens.BrandBronze.copy(alpha = 0.35f),
                    thickness = 1.dp
                )
            }
        },
        bottomBar = {
            Button(
                onClick = { doGenerate() },
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp)
                    .height(UI_PRIMARY_BUTTON_HEIGHT),
                shape = UI_BTN_RADIUS
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.size(8.dp))
                    Text("正在生成…")
                } else {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.size(6.dp))
                    Text("生成文书", fontSize = 16.sp)
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { pad ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // ---------- 外部模型填表快捷入口：一键读剪贴板 JSON → 识别类型 → 填入（无浮层） ----------
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp).clickable { quickFillFromClipboard() },
                    shape = UI_RADIUS_LG,
                    colors = CardDefaults.cardColors(
                        containerColor = com.wb.mdgw.BrandTokens.BrandRed.copy(alpha = 0.10f)
                    )
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = UI_SPACE_CARD, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.ContentPaste,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = com.wb.mdgw.BrandTokens.BrandRed
                        )
                        Spacer(Modifier.size(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text("粘贴 JSON 一键填表", fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
                                color = com.wb.mdgw.BrandTokens.BrandRed)
                            Text("读剪贴板 → 自动识别类型并填入，无需打开浮层",
                                fontSize = 10.sp, color = com.wb.mdgw.BrandTokens.BrandInk)
                        }
                        Icon(
                            Icons.Default.KeyboardArrowRight,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = com.wb.mdgw.BrandTokens.BrandRed
                        )
                    }
                }
            }
            // ---------- 模板目录（默认折叠为一行状态条） ----------
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    shape = UI_RADIUS_LG,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(Modifier.padding(horizontal = UI_SPACE_CARD, vertical = 5.dp)) {
                        // 折叠状态条压成一行：图标 + 标题 + 状态 + 扫描 + 展开
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.Folder,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.size(8.dp))
                            Text("文书模板", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Spacer(Modifier.size(8.dp))
                            Text(
                                when {
                                    !hasAccess -> "未授权"
                                    templates.isEmpty() -> "无模板"
                                    else -> "${templates.size} 个"
                                },
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            OutlinedButton(
                                onClick = {
                                    SettingsStore.saveDocgenTemplateDir(context, templateDir)
                                    rescan()
                                },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.size(2.dp))
                                Text("扫描", fontSize = 11.sp)
                            }
                            IconButton(onClick = { showTemplateCard = !showTemplateCard }, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    if (showTemplateCard) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = if (showTemplateCard) "折叠模板设置" else "展开模板设置",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        // 展开区：路径 / 授权 / 模板列表
                        AnimatedVisibility(visible = showTemplateCard) {
                            Column {
                                Spacer(Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = templateDir,
                                    onValueChange = { templateDir = it },
                                    label = { Text("模板目录路径") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = UI_RADIUS_MD
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "默认 /sdcard/pylaw/mb，把 docx/pdf 模板放进该目录；docx 按规则替换占位符，pdf 原样复制。",
                                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                if (!hasAccess) {
                                    Spacer(Modifier.height(UI_SPACE_CARD))
                                    Button(onClick = { requestStorageAccess() }, modifier = Modifier.fillMaxWidth()) {
                                        Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.size(6.dp))
                                        Text("授予存储权限（所有文件访问）")
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        "需授权后才能读取 /sdcard 下的模板目录。",
                                        fontSize = 11.sp, color = MaterialTheme.colorScheme.error
                                    )
                                } else if (templates.isEmpty()) {
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        "目录为空或不存在：$templateDir（修改路径后点「扫描」）",
                                        fontSize = 12.sp, color = MaterialTheme.colorScheme.outline
                                    )
                                } else {
                                    Spacer(Modifier.height(8.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            "已扫描到 ${templates.size} 个模板",
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.weight(1f)
                                        )
                                        TextButton(
                                            onClick = { showTemplateList = !showTemplateList },
                                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)
                                        ) {
                                            Text(if (showTemplateList) "收起列表" else "查看列表", fontSize = 12.sp)
                                            Icon(
                                                if (showTemplateList) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                                contentDescription = null,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                    }
                                    AnimatedVisibility(visible = showTemplateList) {
                                        Column {
                                            templates.forEach { t ->
                                                Row(
                                                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(
                                                        if (t.isPdf) Icons.Default.PictureAsPdf else Icons.Default.Description,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp),
                                                        tint = MaterialTheme.colorScheme.primary
                                                    )
                                                    Text(
                                                        t.fileName,
                                                        fontSize = 14.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ---------- 类型（原「案件类型 + 文书类型」合并，只能择一） ----------
            item {
                Card(shape = UI_RADIUS_LG, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal = UI_SPACE_CARD, vertical = 6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("类型", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            TextButton(
                                onClick = { showTypeManage = true },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)
                            ) {
                                Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.size(2.dp))
                                Text("管理", fontSize = 11.sp)
                            }
                        }
                        Text(
                            "单选：决定模板前缀与字段，切换时保留已填内容",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            typeList.forEach { dt ->
                                TypeChip(
                                    selected = dt.code == selectedType,
                                    label = "${dt.code} ${dt.label}",
                                    onClick = { switchGenType(dt.code) }
                                )
                            }
                        }
                    }
                }
            }

            // ---------- 主要字段（工具条 + 分组字段合并为一个卡片） ----------
            item {
                Card(shape = UI_RADIUS_LG, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal = UI_SPACE_CARD, vertical = 6.dp)) {
                        // 标题行
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("主要字段", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            IconButton(
                                onClick = {
                                    showSearch = !showSearch
                                    if (!showSearch) keyword = ""
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    if (showSearch) Icons.Default.Close else Icons.Default.Search,
                                    contentDescription = if (showSearch) "关闭搜索" else "搜索字段",
                                    modifier = Modifier.size(17.dp),
                                    tint = if (showSearch) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Box {
                                var menuOpen by remember { mutableStateOf(false) }
                                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Default.MoreVert, contentDescription = "更多", modifier = Modifier.size(18.dp))
                                }
                                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                    DropdownMenuItem(
                                        text = { Text("清空所有值") },
                                        onClick = {
                                            menuOpen = false
                                            pendingDestructive = "clear"
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("重置为「${typeList.firstOrNull { it.code == selectedType }?.label ?: selectedType}」默认结构") },
                                        onClick = {
                                            menuOpen = false
                                            pendingDestructive = "reset"
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("恢复上一次备份") },
                                        enabled = FieldRuleStore.hasBackup(context),
                                        onClick = {
                                            menuOpen = false
                                            doRestoreBackup()
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("导入并重建字段结构") },
                                        onClick = {
                                            menuOpen = false
                                            structureImporter.launch(TEXT_FILE_MIMES)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("复制当前内容到其他类型") },
                                        onClick = {
                                            menuOpen = false
                                            showCopyTo = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("默认值管理") },
                                        onClick = {
                                            menuOpen = false
                                            showDefaultManage = true
                                        }
                                    )
                                }
                            }
                        }
                        // 工具条：来源 + 重建 + 导入导出压在一行，正文说明收进「更多」菜单，把空间留给输入框
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                when (fieldSource) {
                                    "snapshot" -> "来自 ${selectedType} 号模板 · 已填内容已归位"
                                    "template" -> "来自 ${selectedType} 号模板"
                                    "empty" -> "未扫到占位符"
                                    else -> "内置结构"
                                },
                                fontSize = 10.sp,
                                color = if (fieldSource == "empty") MaterialTheme.colorScheme.error
                                        else if (fieldSource == "builtin") MaterialTheme.colorScheme.outline
                                        else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            TextButton(
                                onClick = {
                                    rebuildFieldsForType(selectedType, announce = true, forceFromTemplate = true)
                                },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.size(2.dp))
                                Text("重建", fontSize = 11.sp)
                            }
                            TextButton(
                                onClick = { sharedTextImporter.launch(TEXT_FILE_MIMES) },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                            ) {
                                Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.size(2.dp))
                                Text("导入", fontSize = 11.sp)
                            }
                            TextButton(
                                onClick = { exportRules() },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                            ) {
                                Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.size(2.dp))
                                Text("导出", fontSize = 11.sp)
                            }
                        }
                        if (fieldSource == "empty") {
                            Surface(
                                shape = UI_RADIUS_MD,
                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                            ) {
                                Text(
                                    "未扫到模板占位符：请确认 /sdcard/pylaw/mb 目录已放入 ${selectedType} 号 Word 模板（.docx），" +
                                        "且模板正文含字母占位符。放好后点右侧「重建」重试。",
                                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(UI_SPACE_CARD)
                                )
                            }
                        }
                        AnimatedVisibility(visible = showSearch) {
                            Column {
                                Spacer(Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = keyword,
                                    onValueChange = { keyword = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    placeholder = { Text("搜索字段 / 标签 / 内容", fontSize = 14.sp) },
                                    leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(18.dp)) },
                                    singleLine = true,
                                    shape = UI_RADIUS_MD
                                )
                                Spacer(Modifier.height(6.dp))
                            }
                        }

                        val kw = keyword.trim()
                        if (kw.isNotEmpty()) {
                            // 搜索结果（扁平）
                            val matched = lines.filter {
                                it.isField && (
                                    it.key.contains(kw, true) ||
                                    it.alias.contains(kw) ||
                                    (FieldLabels.labelOf(it.key) ?: "").contains(kw) ||
                                    it.value.contains(kw))
                            }
                            if (matched.isEmpty()) {
                                Text("没有匹配的字段", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline,
                                    modifier = Modifier.padding(8.dp))
                            }
                            matched.forEach { line ->
                                val idx = lines.indexOf(line)
                                FieldRow(
                                    line = line,
                                    onChange = { v -> updateValue(idx, v) },
                                    onEdit = { editIndex = idx },
                                    onDelete = { deleteField(idx) },
                                    isAiFilled = line.key in aiFilledKeys
                                )
                            }
                        } else {
                            // 分组字段
                            buildSections(lines).forEach { section ->
                                val header = section.title ?: "其他字段"
                                val isCollapsed = header in collapsed
                                val sectionHasProcess = section.items.any { (_, l) ->
                                    l.isField && FieldLabels.baseKey(l.key) in FieldLabels.REPEATABLE_BASE
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconButton(onClick = {
                                        collapsed = if (isCollapsed) collapsed - header else collapsed + header
                                    }, modifier = Modifier.size(28.dp)) {
                                        Icon(
                                            if (isCollapsed) Icons.Default.ExpandMore else Icons.Default.ExpandLess,
                                            contentDescription = null
                                        )
                                    }
                                    Text(
                                        section.title ?: "其他字段",
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(onClick = {
                                        addDialogGroup = section.title
                                        showAddDialog = true
                                    }, modifier = Modifier.size(28.dp)) {
                                        Icon(Icons.Default.Add, contentDescription = "在该分组添加字段", modifier = Modifier.size(18.dp))
                                    }
                                    if (section.title != null) {
                                        Box {
                                            IconButton(onClick = { groupMenuFor = section.title },
                                                modifier = Modifier.size(28.dp)) {
                                                Icon(Icons.Default.MoreVert, contentDescription = "分组管理", modifier = Modifier.size(18.dp))
                                            }
                                            DropdownMenu(
                                                expanded = groupMenuFor == section.title,
                                                onDismissRequest = { groupMenuFor = null }
                                            ) {
                                                DropdownMenuItem(
                                                    text = { Text("重命名分组") },
                                                    leadingIcon = { Icon(Icons.Default.Edit, null, Modifier.size(18.dp)) },
                                                    onClick = { groupMenuFor = null; renameGroupFor = section.title }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("在其后新增分组") },
                                                    leadingIcon = { Icon(Icons.Default.CreateNewFolder, null, Modifier.size(18.dp)) },
                                                    onClick = { groupMenuFor = null; newGroupAfter = section.title; showNewGroup = true }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("删除分组", color = MaterialTheme.colorScheme.error) },
                                                    leadingIcon = { Icon(Icons.Default.Delete, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error) },
                                                    onClick = { groupMenuFor = null; deleteGroupFor = section.title }
                                                )
                                            }
                                        }
                                    }
                                }
                                AnimatedVisibility(visible = !isCollapsed) {
                                    Column {
                                        toFieldRender(section.items).forEach { r ->
                                            when (r) {
                                                is FieldRender.Single -> {
                                                    val line = r.line
                                                    if (line.isComment) {
                                                        Text(
                                                            line.text,
                                                            fontSize = 12.sp,
                                                            fontWeight = FontWeight.Medium,
                                                            color = MaterialTheme.colorScheme.tertiary,
                                                            modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp)
                                                        )
                                                    } else if (line.isField) {
                                                        FieldRow(
                                                            line = line,
                                                            onChange = { v -> updateValue(r.index, v) },
                                                            onEdit = { editIndex = r.index },
                                                            onDelete = { deleteField(r.index) },
                                                            canMoveUp = DefaultFields.canMoveField(lines, r.index, true),
                                                            canMoveDown = DefaultFields.canMoveField(lines, r.index, false),
                                                            onMoveUp = { moveField(r.index, true) },
                                                            onMoveDown = { moveField(r.index, false) },
                                                            isAiFilled = line.key in aiFilledKeys
                                                        )
                                                    }
                                                }
                                                is FieldRender.Process -> ProcessGroupCard(
                                                    number = r.number,
                                                    time = r.time,
                                                    way = r.way,
                                                    content = r.content,
                                                    onValue = { idx, v -> updateValue(idx, v) },
                                                    onEnsure = { n -> ensureProcess(n) },
                                                    onDelete = { n -> deleteProcess(n) }
                                                )
                                            }
                                        }
                                        if (sectionHasProcess) {
                                            Spacer(Modifier.height(4.dp))
                                            OutlinedButton(
                                                onClick = { addProcess() },
                                                modifier = Modifier.fillMaxWidth(),
                                                shape = UI_RADIUS_MD,
                                                contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 4.dp)
                                            ) {
                                                Icon(Icons.Default.Add, null, Modifier.size(16.dp))
                                                Spacer(Modifier.size(4.dp))
                                                Text("添加过程", fontSize = 14.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // 底部全宽添加按钮
                        Spacer(Modifier.height(6.dp))
                        if (DefaultFields.processGroupTitle(lines) == null) {
                            OutlinedButton(
                                onClick = { addProcess() },
                                modifier = Modifier.fillMaxWidth(),
                                shape = UI_RADIUS_MD
                            ) {
                                Icon(Icons.Default.PlaylistAdd, null, Modifier.size(18.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("添加办案过程分组")
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(UI_SPACE_CARD)) {
                            OutlinedButton(
                                onClick = { newGroupAfter = null; showNewGroup = true },
                                modifier = Modifier.weight(1f),
                                shape = UI_RADIUS_MD
                            ) {
                                Icon(Icons.Default.CreateNewFolder, null, Modifier.size(18.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("新增分组")
                            }
                            Button(
                                onClick = { addDialogGroup = null; showAddDialog = true },
                                modifier = Modifier.weight(1f),
                                shape = UI_RADIUS_MD
                            ) {
                                Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("添加字段")
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(8.dp)) }
        }
    }

    // ---------- 类型管理对话框 ----------
    if (showTypeManage) {
        TypeManageDialog(
            initial = typeList,
            onDismiss = { showTypeManage = false },
            onSave = { persistTypeList(it) }
        )
    }

    // ---------- 添加字段对话框 ----------
    if (showAddDialog) {
        AddFieldDialog(
            templates = templates,
            defaults = defaults,
            standardKeys = standardKeys,
            existingKeys = lines.filter { it.isField }.map { it.key }.toSet(),
            initialGroup = addDialogGroup,
            availableGroups = DefaultFields.listGroups(lines),
            onDismiss = { showAddDialog = false },
            onAdd = { key, value, alias, group ->
                addField(key, value, alias, group)
                scope.launch { snackbar.showSnackbar("已添加字段 $key") }
            }
        )
    }

    // ---------- 编辑字段对话框 ----------
    if (editIndex >= 0 && editIndex < lines.size) {
        val line = lines[editIndex]
        if (line.isField) {
            EditFieldDialog(
                line = line,
                originalIsStandard = line.key in standardKeys,
                isKeyDuplicate = { k -> lines.any { it.isField && it.key == k } },
                groups = DefaultFields.listGroups(lines),
                currentGroup = DefaultFields.groupOfField(lines, editIndex),
                onDismiss = { editIndex = -1 },
                onSaveAndMove = { k, v, a, moveTo ->
                    updateField(editIndex, k, v, a)
                    if (moveTo != null) {
                        val nl = DefaultFields.moveFieldToGroup(lines, editIndex, moveTo)
                        persistLines(nl)
                    }
                    editIndex = -1
                    scope.launch { snackbar.showSnackbar("已保存字段 $k") }
                },
                onSetDefault = { k, v ->
                    setFieldDefault(k, v)
                    scope.launch { snackbar.showSnackbar("已将当前值设为「${FieldLabels.displayName(k)}」的默认值") }
                }
            )
        }
    }

    // ---------- 默认值管理弹窗（按文书类型码分开存） ----------
    if (showDefaultManage) {
        val code = selectedType
        val typeLabel = typeList.firstOrNull { it.code == code }?.label ?: code
        DefaultValuesDialog(
            typeLabel = typeLabel,
            entries = DefaultFields.defaultEntries(context, lines, caseTypeId),
            builtin = DefaultFields.builtinDefaults(context, caseTypeId),
            initial = userDefaults,
            onDismiss = { showDefaultManage = false },
            onSave = { overrides ->
                DefaultValueStore.save(context, code, overrides)
                userDefaults = overrides
                showDefaultManage = false
                scope.launch { snackbar.showSnackbar("已保存「$typeLabel」的字段默认值；重置或新增字段时生效") }
            }
        )
    }

    // ---------- 复制当前内容到其他类型 ----------
    if (showCopyTo) {
        AlertDialog(
            onDismissRequest = { showCopyTo = false },
            title = { Text("复制当前内容到其他类型") },
            text = {
                Column {
                    Text(
                        "把「${typeList.firstOrNull { it.code == selectedType }?.label ?: selectedType}」当前的结构与已填内容，整份覆盖到所选类型；当前类型不受影响。",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    val others = typeList.filter { it.code != selectedType }
                    if (others.isEmpty()) {
                        Text("没有其他类型可复制", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.padding(8.dp))
                    } else {
                        LazyColumn(Modifier.heightIn(max = 320.dp)) {
                            items(others, key = { it.code }) { target ->
                                TextButton(
                                    onClick = {
                                        TypeStructureStore.save(context, target.code, FieldDoc(lines, System.currentTimeMillis()))
                                        showCopyTo = false
                                        scope.launch {
                                            snackbar.showSnackbar("已把当前内容复制到「${
                                                target.label
                                            }」；切到该类型即可看到")
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("${target.code} ${target.label}", modifier = Modifier.weight(1f),
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Start)
                                    Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showCopyTo = false }) { Text("取消") } }
        )
    }

    // ---------- 分组：重命名弹窗 ----------
    renameGroupFor?.let { old ->
        var name by remember(old) { mutableStateOf(old) }
        AlertDialog(
            onDismissRequest = { renameGroupFor = null },
            title = { Text("重命名分组") },
            text = {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("分组名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = UI_RADIUS_MD
                )
            },
            confirmButton = {
                Button(onClick = {
                    val nt = name.trim()
                    if (nt.isNotEmpty() && nt != old) doRenameGroup(old, nt)
                    renameGroupFor = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renameGroupFor = null }) { Text("取消") } }
        )
    }

    // ---------- 分组：新增弹窗 ----------
    if (showNewGroup) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewGroup = false },
            title = { Text("新增分组") },
            text = {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("分组名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = UI_RADIUS_MD
                )
            },
            confirmButton = {
                Button(onClick = {
                    val nt = name.trim()
                    if (nt.isNotEmpty()) doAddGroup(nt, newGroupAfter)
                    showNewGroup = false
                }) { Text("新增") }
            },
            dismissButton = { TextButton(onClick = { showNewGroup = false }) { Text("取消") } }
        )
    }

    // ---------- 分组：删除弹窗 ----------
    deleteGroupFor?.let { title ->
        AlertDialog(
            onDismissRequest = { deleteGroupFor = null },
            title = { Text("删除分组「$title」") },
            text = { Text("是否同时删除该分组下的字段？") },
            confirmButton = {
                TextButton(onClick = {
                    doDeleteGroup(title, deleteFields = true)
                    deleteGroupFor = null
                }) { Text("连字段删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        doDeleteGroup(title, deleteFields = false)
                        deleteGroupFor = null
                    }) { Text("仅删标题") }
                    TextButton(onClick = { deleteGroupFor = null }) { Text("取消") }
                }
            }
        )
    }

    // ---------- 破坏性操作确认 ----------
    pendingDestructive?.let { kind ->
        val isReset = kind == "reset"
        AlertDialog(
            onDismissRequest = { pendingDestructive = null },
            title = {
                Text(if (isReset) "重置为「${typeList.firstOrNull { it.code == selectedType }?.label ?: selectedType}」默认结构" else "清空所有字段值")
            },
            text = {
                Text(
                    if (isReset)
                        "字段结构会回到该类型模板的预留字段（无模板则用内置默认）：你增删的字段、改过的显示名和所有已填内容都会清除。" +
                            "执行前会自动留一份备份，之后可用菜单里的「恢复上一次备份」找回。"
                    else
                        "所有字段的已填内容会被清成空值（字段结构与显示名保留）。" +
                            "执行前会自动留一份备份，之后可用菜单里的「恢复上一次备份」找回。",
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                Button(onClick = {
                    pendingDestructive = null
                    if (isReset) doResetStructure() else doClearValues()
                }) { Text(if (isReset) "重置" else "清空") }
            },
            dismissButton = { TextButton(onClick = { pendingDestructive = null }) { Text("取消") } }
        )
    }

    // ---------- 结果弹窗 ----------
    output?.let { out ->
        val failed = out.results.filter { !it.success }
        // 「你手填过、但本次所选模板里没有对应占位符」的字段才值得提示：
        // 只带默认值的字段没进文书是常态，逐个提示会变成噪音。
        val typeDefaults = DefaultFields.effectiveDefaultsByKey(context, caseTypeId, userDefaults)
        val typedUnused = lines
            .filter { it.isField && it.value.isNotBlank() && it.value != typeDefaults[it.key] }
            .map { it.key }
            .filter { it !in out.templateKeys }
        AlertDialog(
            onDismissRequest = { output = null },
            title = { Text("生成完成") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("成功 ${out.successCount} 个，失败 ${failed.size} 个", fontSize = 14.sp)
                    Text("保存位置：下载 / 陈律文档 / ${out.caseDir}/", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    // 成功文件逐份列出，可直接打开核对内容（律师生成后第一需求）
                    val succeeded = out.results.filter { it.success }
                    if (succeeded.isNotEmpty()) {
                        Spacer(Modifier.height(UI_SPACE_CARD))
                        Text("点击文件名可直接打开核对：", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        succeeded.forEach { r ->
                            TextButton(
                                onClick = {
                                    r.uri?.let { uri ->
                                        val mime = if (r.outputName?.lowercase()?.endsWith(".pdf") == true)
                                            FileUtils.PDF_MIME else FileUtils.DOCX_MIME
                                        runCatching { context.startActivity(FileUtils.openIntent(uri, mime)) }
                                            .onFailure { scope.launch { snackbar.showSnackbar("无法打开：${it.message ?: ""}") } }
                                    }
                                },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(r.outputName ?: r.templateName, fontSize = 13.sp)
                            }
                        }
                    }
                    if (out.sharedTextPath != null) {
                        Text("已归档 shared_text.txt 到该文件夹", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    if (failed.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text("失败项：", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        failed.take(8).forEach {
                            Text("· ${it.templateName}：${it.error}", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    // 对账：模板有 / 表单没有 —— 这次被留白的占位符
                    if (out.blankedTemplateKeys.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "模板里有 ${out.blankedTemplateKeys.size} 个占位符没有对应字段，本次已留白：",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            out.blankedTemplateKeys.take(24).joinToString("、") +
                                if (out.blankedTemplateKeys.size > 24) " …" else "",
                            fontSize = 11.sp
                        )
                        TextButton(
                            onClick = {
                                out.blankedTemplateKeys.forEach { addField(it, "") }
                                scope.launch {
                                    snackbar.showSnackbar("已把 ${out.blankedTemplateKeys.size} 个占位符补成字段，填值后重新生成")
                                }
                            },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                        ) { Text("全部补成字段", fontSize = 12.sp) }
                    }
                    // 对账：你填过、但所选模板没有占位符 —— 这些内容不会进文书
                    if (out.templateKeys.isNotEmpty() && typedUnused.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "另有 ${typedUnused.size} 个字段你填了内容，但本次所选模板里没有占位符，不会出现在文书上：",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            typedUnused.take(24).joinToString("、") {
                                val label = FieldLabels.labelOf(it)
                                if (label.isNullOrBlank()) it else "$it($label)"
                            } + if (typedUnused.size > 24) " …" else "",
                            fontSize = 11.sp
                        )
                    }
                }
            },
            confirmButton = {
                if (out.zipUri != null) {
                    Button(onClick = {
                        val intent = FileUtils.shareIntent(out.zipUri, out.zipName, "application/zip")
                        context.startActivity(Intent.createChooser(intent, "分享 ${out.zipName}"))
                    }) { Text("分享全部 ZIP") }
                } else {
                    TextButton(onClick = { output = null }) { Text("关闭") }
                }
            },
            dismissButton = {
                if (out.zipUri != null) {
                    TextButton(onClick = { output = null }) { Text("关闭") }
                }
            }
        )
    }

    // 批量生成浮层：多案件逐案套用模板生成
    if (showBatch) {
        com.wb.mdgw.batch.BatchSheet(
            config = com.wb.mdgw.batch.BatchSheetConfig(
                kind = com.wb.mdgw.batch.Batch.KIND_DOCGEN,
                title = "生成文书",
                currentSnapshot = {
                    DocGenBatchBridge.snapshot(selectedType, FieldDoc(lines).toMap())
                },
                suggestName = { DocGenBatchBridge.suggestName(it) },
                generateOne = { case, subDir ->
                    DocGenBatchBridge.generate(context, case, subDir) {
                        DocTemplateDir.scan(templateDir)
                    }
                },
                snapshotOfColumns = { DocGenBatchBridge.columnsToSnapshot(it) },
                columnsOfSnapshot = { DocGenBatchBridge.columnsOfSnapshot(it) }
            ),
            onDismiss = { showBatch = false }
        )
    }

    // 案件档案带入：委托人四要素 + 案由 + 案号（其余字段保留原值手填）
    if (showCasePicker) {
        val profiles = remember { CaseProfileStore.load(context) }
        CasePartyPickerDialog(
            targetRoleTag = "plaintiff_person",
            profiles = profiles,
            caseOnly = true,
            onPick = { profile, party ->
                val (doc, changed) = applyProfileToFieldDoc(
                    FieldDoc(lines, aiFilledKeys = aiFilledKeys, aiFilledAt = aiFilledAt),
                    profile, party
                )
                if (changed > 0) {
                    persistLines(doc.lines)
                    scope.launch { snackbar.showSnackbar("已从「${profile.displayName}」带入 $changed 个字段") }
                } else {
                    scope.launch { snackbar.showSnackbar("档案中无可带入的信息") }
                }
                showCasePicker = false
            },
            onDismiss = { showCasePicker = false }
        )
    }

    // AI 填表浮层：识别完成/缓存复用自动填入，逐条勾选可微调
    if (showAiFill) {
        // v5.2.0：caseKey 用「类型码 + 委托人值」稳定标识，字段结构随模板变化时缓存仍命中
        val caseAnchor = FieldDoc(lines).toMap()["weitr"].orEmpty().trim()
        DocGenAiFillSheet(
            docTypeCode = selectedType,
            caseKey = caseAnchor.ifBlank { "default" },
            doc = FieldDoc(lines, aiFilledKeys = aiFilledKeys, aiFilledAt = aiFilledAt),
            typeList = typeList,
            onSwitchType = { code, done -> switchGenType(code, done) },
            onApply = { newLines, aiKeys -> persistAiFill(newLines, aiKeys) },
            onDismiss = { showAiFill = false }
        )
    }
}

/** 实心分段按钮：选中=主题色实底白字+✓，未选=浅底描边（比 FilterChip 更醒目） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TypeChip(
    selected: Boolean,
    label: String,
    onClick: () -> Unit
) {
    val container = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface
    val content = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Surface(
        onClick = onClick,
        shape = UI_RADIUS_MD,
        color = container,
        contentColor = content,
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = UI_SPACE_CARD, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selected) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(12.dp))
                Spacer(Modifier.size(2.dp))
            }
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}

/** 类型可绑定的字段结构：id 为 [CaseTypeStore] 的资源名，空串 = 不切换当前表单 */
private val STRUCTURE_OPTIONS: List<Pair<String, String>> = listOf(
    "" to "通用 / 不切换",
    CaseTypeStore.ID_CIVIL_ENTRUST to "民事委托",
    CaseTypeStore.ID_CRIMINAL_ENTRUST to "刑事委托",
    CaseTypeStore.ID_CRIMINAL_AID to "刑事法援",
    CaseTypeStore.ID_CIVIL_AID to "民事法援"
)

/** 单个类型的编辑行：类型码 / 显示名 / 绑定的字段结构 */
@Composable
private fun TypeEditRow(
    item: DocTypeItem,
    onEdit: (DocTypeItem) -> Unit,
    onDelete: () -> Unit
) {
    val codeFilter = remember { Regex("[^A-Za-z0-9]") }
    var structureMenu by remember { mutableStateOf(false) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = item.code,
                onValueChange = { onEdit(item.copy(code = codeFilter.replace(it, ""))) },
                label = { Text("码", fontSize = 11.sp) },
                singleLine = true,
                modifier = Modifier.width(78.dp)
            )
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                value = item.label,
                onValueChange = { onEdit(item.copy(label = it)) },
                label = { Text("显示名", fontSize = 11.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "删除类型", modifier = Modifier.size(18.dp))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "字段结构",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(6.dp))
            Box {
                TextButton(
                    onClick = { structureMenu = true },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                ) {
                    Text(
                        STRUCTURE_OPTIONS.firstOrNull { it.first == item.caseTypeId }?.second
                            ?: item.caseTypeId.ifBlank { "通用 / 不切换" },
                        fontSize = 11.sp
                    )
                    Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                DropdownMenu(expanded = structureMenu, onDismissRequest = { structureMenu = false }) {
                    STRUCTURE_OPTIONS.forEach { (id, label) ->
                        DropdownMenuItem(
                            text = { Text(label, fontSize = 12.sp) },
                            onClick = {
                                onEdit(item.copy(caseTypeId = id))
                                structureMenu = false
                            }
                        )
                    }
                }
            }
        }
    }
}

/** 类型管理：增、删、改 类型码 / 显示名 / 字段结构（合并后只此一处管理入口） */
@Composable
private fun TypeManageDialog(
    initial: List<DocTypeItem>,
    onDismiss: () -> Unit,
    onSave: (List<DocTypeItem>) -> Unit
) {
    var items by remember { mutableStateOf(initial) }
    var newCode by remember { mutableStateOf("") }
    var newLabel by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    val codeFilter = remember { Regex("[^A-Za-z0-9]") }

    fun addType() {
        val code = newCode.trim()
        val label = newLabel.trim()
        if (code.isEmpty() || label.isEmpty()) {
            error = "类型码和显示名都不能为空"
            return
        }
        if (items.any { it.code.equals(code, ignoreCase = true) }) {
            error = "类型码 $code 已存在"
            return
        }
        items = items + DocTypeItem(code, label)
        newCode = ""
        newLabel = ""
        error = ""
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("管理类型") },
        text = {
            Column(
                Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "类型码对应文件名中的数字/字母（生成时按「文件名包含该码」筛选）；" +
                        "字段结构决定选中该类型时用哪套默认表单，不绑定则沿用当前表单。只能选一个类型。",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                items.forEachIndexed { idx, item ->
                    TypeEditRow(
                        item = item,
                        onEdit = { edited ->
                            items = items.toMutableList().also { it[idx] = edited }
                        },
                        onDelete = { items = items.filterIndexed { i, _ -> i != idx } }
                    )
                }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Text("新增类型", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newCode,
                        onValueChange = { newCode = codeFilter.replace(it, "") },
                        label = { Text("码", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.width(78.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedTextField(
                        value = newLabel,
                        onValueChange = { newLabel = it },
                        label = { Text("显示名", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Surface(
                        onClick = { addType() },
                        shape = androidx.compose.foundation.shape.CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Add, contentDescription = "添加类型")
                        }
                    }
                }
                if (error.isNotEmpty()) {
                    Text(error, fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val valid = items.filter { it.code.isNotBlank() && it.label.isNotBlank() }
                val codes = valid.map { it.code.lowercase() }
                error = when {
                    valid.isEmpty() -> "至少保留一个类型"
                    codes.size != codes.distinct().size -> "存在重复的类型码"
                    else -> ""
                }
                if (error.isEmpty()) {
                    onSave(valid)
                    onDismiss()
                }
            }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

/**
 * 字段行：输入框 + 单个「⋮」操作菜单。
 * 上移/下移/编辑/删除默认折叠进菜单，把横向空间让给输入框；搜索态不提供移动项。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FieldRow(
    line: RuleLine,
    onChange: (String) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    canMoveUp: Boolean = false,
    canMoveDown: Boolean = false,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    isAiFilled: Boolean = false
) {
    var menuOpen by remember { mutableStateOf(false) }
    val movable = onMoveUp != null && onMoveDown != null
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { FieldInput(line, onChange, isAiFilled) }
        Box {
            IconButton(
                onClick = { menuOpen = true },
                modifier = Modifier.size(UI_TOUCH_TARGET)
            ) {
                Icon(
                    Icons.Default.MoreVert,
                    contentDescription = "字段操作",
                    modifier = Modifier.size(20.dp)
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                if (movable) {
                    DropdownMenuItem(
                        text = { Text("上移") },
                        onClick = { menuOpen = false; onMoveUp?.invoke() },
                        enabled = canMoveUp,
                        leadingIcon = { Icon(Icons.Default.KeyboardArrowUp, contentDescription = null) }
                    )
                    DropdownMenuItem(
                        text = { Text("下移") },
                        onClick = { menuOpen = false; onMoveDown?.invoke() },
                        enabled = canMoveDown,
                        leadingIcon = { Icon(Icons.Default.KeyboardArrowDown, contentDescription = null) }
                    )
                }
                DropdownMenuItem(
                    text = { Text("编辑") },
                    onClick = { menuOpen = false; onEdit() },
                    leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) }
                )
                DropdownMenuItem(
                    text = { Text("删除", color = MaterialTheme.colorScheme.error) },
                    onClick = { menuOpen = false; onDelete() },
                    leadingIcon = {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FieldInput(line: RuleLine, onChange: (String) -> Unit, isAiFilled: Boolean = false) {
    val display = FieldLabels.displayName(line.key, line.alias)
    val isLong = FieldLabels.isLong(line.key)
    OutlinedTextField(
        value = line.value,
        onValueChange = onChange,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (isLong) Modifier else Modifier.heightIn(min = 44.dp))
            .padding(vertical = 2.dp),
        textStyle = androidx.compose.ui.text.TextStyle(
            fontSize = 14.sp,
            lineHeight = 18.sp
        ),
        label = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (display == line.key) line.key else "$display（${line.key}）",
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontSize = 12.sp
                )
                if (isAiFilled) {
                    Spacer(Modifier.width(4.dp))
                    Surface(shape = UI_RADIUS_MD, color = BrandTokens.BrandRed.copy(alpha = 0.12f)) {
                        Text("AI", fontSize = BrandTokens.TYPE_BADGE_SP.sp, color = BrandTokens.BrandRed,
                            modifier = Modifier.padding(horizontal = 4.dp))
                    }
                }
            }
        },
        singleLine = !isLong,
        minLines = if (isLong) 3 else 1,
        shape = UI_RADIUS_MD
    )
}

// ==================== 办案过程成组卡片 ====================

/** 一条办案过程（过程时间 / 过程方式 / 过程内容）成组卡片；缺失字段显示补回按钮 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProcessGroupCard(
    number: Int,
    time: Pair<Int, RuleLine>?,
    way: Pair<Int, RuleLine>?,
    content: Pair<Int, RuleLine>?,
    onValue: (Int, String) -> Unit,
    onEnsure: (Int) -> Unit,
    onDelete: (Int) -> Unit
) {
    Surface(
        shape = UI_RADIUS_MD,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
    ) {
        Column(Modifier.padding(UI_SPACE_CARD)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "过程 $number",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { onDelete(number) }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Delete, contentDescription = "删除过程 $number", modifier = Modifier.size(16.dp))
                }
            }
            Spacer(Modifier.height(4.dp))
            Row {
                Box(Modifier.weight(1f)) {
                    if (time != null) ProcessSmallField(time, "过程时间", onValue)
                    else MissingFieldButton("＋时间") { onEnsure(number) }
                }
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (way != null) ProcessSmallField(way, "过程方式", onValue)
                    else MissingFieldButton("＋方式") { onEnsure(number) }
                }
            }
            Spacer(Modifier.height(6.dp))
            if (content != null) {
                ProcessContentField(content, onValue)
            } else {
                OutlinedButton(
                    onClick = { onEnsure(number) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = UI_RADIUS_MD,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 6.dp)
                ) { Text("＋ 添加过程内容", fontSize = 12.sp) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProcessSmallField(p: Pair<Int, RuleLine>, label: String, onValue: (Int, String) -> Unit) {
    OutlinedTextField(
        value = p.second.value,
        onValueChange = { onValue(p.first, it) },
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        label = { Text(label, fontSize = 11.sp, maxLines = 1) },
        singleLine = true,
        shape = UI_RADIUS_MD
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProcessContentField(p: Pair<Int, RuleLine>, onValue: (Int, String) -> Unit) {
    OutlinedTextField(
        value = p.second.value,
        onValueChange = { onValue(p.first, it) },
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        label = { Text("过程内容", fontSize = 11.sp) },
        minLines = 2,
        shape = UI_RADIUS_MD
    )
}

@Composable
private fun MissingFieldButton(text: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        shape = UI_RADIUS_MD,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = UI_SPACE_MD)
    ) { Text(text, fontSize = 12.sp) }
}

// ==================== 添加字段对话框 ====================

private data class DefaultGroup(val title: String, val fields: List<RuleLine>)
private data class DefaultFieldItem(val group: String?, val key: String, val label: String)

@Composable
private fun AddFieldDialog(
    templates: List<DocTemplateFile>,
    defaults: List<RuleLine>,
    standardKeys: List<String>,
    existingKeys: Set<String>,
    initialGroup: String?,
    availableGroups: List<String>,
    onDismiss: () -> Unit,
    onAdd: (key: String, value: String, alias: String, group: String?) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var scan by remember { mutableStateOf<DocxPlaceholders.ScanResult?>(null) }
    var showCustom by remember { mutableStateOf(false) }
    var customKey by remember { mutableStateOf("") }
    var customAlias by remember { mutableStateOf("") }
    var customValue by remember { mutableStateOf("") }

    // 目标分组：null=自动归类（默认字段回原分组，自定义字段进「自定义字段」）
    var targetGroup by remember { mutableStateOf(initialGroup) }
    var groupMenuOpen by remember { mutableStateOf(false) }

    // 打开即扫描模板（IO）
    LaunchedEffect(Unit) {
        scan = withContext(Dispatchers.IO) {
            val docxBytes = templates.filter { it.isDocx }.mapNotNull { it.readBytes() }
            DocxPlaceholders.scan(docxBytes, standardKeys)
        }
    }

    // 默认字段分组
    val groups = remember(defaults) {
        val result = mutableListOf<DefaultGroup>()
        var title: String? = null
        var cur = mutableListOf<RuleLine>()
        fun flush() {
            if (cur.isNotEmpty()) result.add(DefaultGroup(title ?: "其他字段", cur))
            cur = mutableListOf()
        }
        defaults.forEach { l ->
            when {
                l.isGroup -> { flush(); title = l.text }
                l.isField -> cur.add(l)
            }
        }
        flush()
        result
    }
    val allItems = remember(defaults) {
        val list = mutableListOf<DefaultFieldItem>()
        var g: String? = null
        defaults.forEach { l ->
            when {
                l.isGroup -> g = l.text
                l.isField -> list.add(DefaultFieldItem(g, l.key, FieldLabels.displayName(l.key, l.alias)))
            }
        }
        list
    }

    var expandedGroups by remember {
        mutableStateOf(buildSet {
            add("委托授权"); add("授权")
            if (initialGroup != null) add(initialGroup)
        })
    }

    val q = query.trim()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加字段") },
        text = {
            Column {
                // 目标分组选择
                Box {
                    OutlinedButton(
                        onClick = { groupMenuOpen = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = UI_RADIUS_MD,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.FolderOpen, null, Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(
                            "添加到：" + (targetGroup ?: "自动归类"),
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp))
                    }
                    DropdownMenu(expanded = groupMenuOpen, onDismissRequest = { groupMenuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("自动归类（默认）") },
                            onClick = { targetGroup = null; groupMenuOpen = false }
                        )
                        availableGroups.forEach { g ->
                            DropdownMenuItem(
                                text = { Text(g, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                onClick = { targetGroup = g; groupMenuOpen = false }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("搜索标签 / key / 分类", fontSize = 14.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(18.dp)) },
                    singleLine = true,
                    shape = UI_RADIUS_MD
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.fillMaxWidth().height(380.dp)) {
                    if (q.isNotEmpty()) {
                        // ---- 搜索：跨来源扁平化 ----
                        val matched = allItems.filter {
                            it.key.contains(q, true) || it.label.contains(q, true) ||
                                (it.group?.contains(q, true) == true)
                        }
                        val unknownMatched = (scan?.unknown ?: emptyList())
                            .filter { it.contains(q, true) && it !in matched.map { m -> m.key } }
                        items(matched, key = { "s-" + it.key }) { item ->
                            PickerRow(
                                label = item.label,
                                key = item.key,
                                subtitle = item.group ?: "",
                                exists = item.key in existingKeys,
                                onAdd = { onAdd(item.key, "", "", targetGroup) }
                            )
                        }
                        items(unknownMatched, key = { "su-" + it }) { k ->
                            PickerRow(
                                label = k, key = k, subtitle = "疑似模板占位符",
                                exists = k in existingKeys,
                                onAdd = { onAdd(k, "", "", targetGroup) }
                            )
                        }
                        if (matched.isEmpty() && unknownMatched.isEmpty()) {
                            item { Text("没有匹配的字段", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline) }
                        }
                    } else {
                        // ---- ① 模板需要 ----
                        item {
                            Text("模板需要（扫描自模板，未添加）",
                                fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 4.dp, bottom = 4.dp))
                        }
                        val needStandard = scan?.standard?.filter { it !in existingKeys } ?: emptyList()
                        val needUnknown = scan?.unknown?.filter { it !in existingKeys } ?: emptyList()
                        if (scan == null) {
                            item {
                                Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.size(8.dp))
                                    Text("正在扫描模板…", fontSize = 12.sp)
                                }
                            }
                        } else if (needStandard.isEmpty() && needUnknown.isEmpty()) {
                            item {
                                Text("模板需要的字段都已添加（或未在模板中扫到占位符）",
                                    fontSize = 11.sp, color = MaterialTheme.colorScheme.outline,
                                    modifier = Modifier.padding(8.dp))
                            }
                        } else {
                            items(needStandard, key = { "t-" + it }) { k ->
                                val item = allItems.firstOrNull { it.key == k }
                                PickerRow(
                                    label = item?.label ?: k,
                                    key = k,
                                    subtitle = item?.group ?: "标准字段",
                                    exists = false,
                                    onAdd = { onAdd(k, "", "", targetGroup) }
                                )
                            }
                            items(needUnknown, key = { "u-" + it }) { k ->
                                PickerRow(
                                    label = k, key = k, subtitle = "疑似自定义占位符",
                                    exists = false,
                                    onAdd = { onAdd(k, "", "", targetGroup) }
                                )
                            }
                        }

                        // ---- ② 标准字段（按分类） ----
                        item {
                            Text("标准字段（按分类）",
                                fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = UI_SPACE_CARD, bottom = 2.dp))
                        }
                        groups.forEach { g ->
                            item(key = "gh-" + g.title) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        expandedGroups = if (g.title in expandedGroups)
                                            expandedGroups - g.title else expandedGroups + g.title
                                    }.padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        if (g.title in expandedGroups) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        null, Modifier.size(18.dp)
                                    )
                                    Text(g.title, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(start = 4.dp))
                                }
                            }
                            if (g.title in expandedGroups) {
                                items(g.fields, key = { "g-" + g.title + "-" + it.key }) { f ->
                                    PickerRow(
                                        label = FieldLabels.displayName(f.key, f.alias),
                                        key = f.key,
                                        subtitle = null,
                                        exists = f.key in existingKeys,
                                        onAdd = { onAdd(f.key, "", "", targetGroup) }
                                    )
                                }
                            }
                        }

                        // ---- ③ 自定义（手动） ----
                        item(key = "custom-head") {
                            TextButton(onClick = { showCustom = !showCustom },
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                                Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                                Spacer(Modifier.size(4.dp))
                                Text(if (showCustom) "收起自定义字段" else "自定义字段（手动输入 key）")
                            }
                        }
                        if (showCustom) {
                            item(key = "custom-body") {
                                Column {
                                    val keyValid = KEY_REGEX.matches(customKey.trim())
                                    val keyExists = customKey.trim() in existingKeys
                                    OutlinedTextField(
                                        value = customKey, onValueChange = { customKey = it },
                                        label = { Text("字段名 key（字母开头）") },
                                        singleLine = true,
                                        isError = customKey.isNotEmpty() && (!keyValid || keyExists),
                                        supportingText = {
                                            when {
                                                customKey.isNotBlank() && keyExists -> Text("该字段已存在")
                                                customKey.isNotBlank() && !keyValid -> Text("需字母开头、仅字母数字，如 zdy1")
                                                else -> Text("模板里没有、标准字段里也没有时使用")
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = UI_RADIUS_MD
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    OutlinedTextField(
                                        value = customAlias, onValueChange = { customAlias = it },
                                        label = { Text("显示名（中文备注，可选）") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = UI_RADIUS_MD
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    OutlinedTextField(
                                        value = customValue, onValueChange = { customValue = it },
                                        label = { Text("初始值（可留空）") },
                                        minLines = 2,
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = UI_RADIUS_MD
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Button(
                                        enabled = keyValid && !keyExists,
                                        onClick = {
                                            onAdd(customKey.trim(), customValue, customAlias.trim(), targetGroup)
                                            customKey = ""; customAlias = ""; customValue = ""
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) { Text("添加自定义字段") }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}

/** 添加弹窗里的一行：名称 + key + 已添加/＋ */
@Composable
private fun PickerRow(
    label: String,
    key: String,
    subtitle: String?,
    exists: Boolean,
    onAdd: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                if (label == key) key else "$label（$key）",
                fontSize = 14.sp,
                color = if (exists) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface
            )
            if (subtitle != null) {
                Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (exists) {
            Text("已添加", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
        } else {
            IconButton(onClick = onAdd, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Add, contentDescription = "添加 $key", modifier = Modifier.size(18.dp))
            }
        }
    }
}

// ==================== 编辑字段对话框 ====================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditFieldDialog(
    line: RuleLine,
    originalIsStandard: Boolean,
    isKeyDuplicate: (String) -> Boolean,
    groups: List<String>,
    currentGroup: String?,
    onDismiss: () -> Unit,
    onSaveAndMove: (key: String, value: String, alias: String, moveTo: String?) -> Unit,
    onSetDefault: (key: String, value: String) -> Unit
) {
    var key by remember { mutableStateOf(line.key) }
    var value by remember { mutableStateOf(line.value) }
    var alias by remember { mutableStateOf(line.alias) }
    var targetGroup by remember { mutableStateOf(currentGroup) }
    var groupMenuOpen by remember { mutableStateOf(false) }

    val keyValid = KEY_REGEX.matches(key.trim())
    val keyChanged = key.trim() != line.key
    val dup = keyChanged && isKeyDuplicate(key.trim())

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑字段") },
        text = {
            Column {
                OutlinedTextField(
                    value = key, onValueChange = { key = it },
                    label = { Text("字段名 key") },
                    singleLine = true,
                    isError = key.isNotEmpty() && (!keyValid || dup),
                    supportingText = {
                        when {
                            key.isNotBlank() && dup -> Text("该 key 已存在")
                            key.isNotBlank() && !keyValid -> Text("需字母开头、仅字母数字")
                            else -> Text("修改 key 会影响模板占位符匹配")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = UI_RADIUS_MD
                )
                Spacer(Modifier.height(6.dp))
                // 所属分组
                Box {
                    OutlinedButton(
                        onClick = { groupMenuOpen = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = UI_RADIUS_MD,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Default.FolderOpen, null, Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("所属分组：" + (targetGroup ?: "其他字段"), fontSize = 14.sp,
                            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp))
                    }
                    DropdownMenu(expanded = groupMenuOpen, onDismissRequest = { groupMenuOpen = false }) {
                        groups.forEach { g ->
                            DropdownMenuItem(
                                text = { Text(g, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                onClick = { targetGroup = g; groupMenuOpen = false }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = alias, onValueChange = { alias = it },
                    label = { Text("显示名（中文备注，可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = UI_RADIUS_MD
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = value, onValueChange = { value = it },
                    label = { Text("字段值") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                    shape = UI_RADIUS_MD
                )
                TextButton(
                    enabled = keyValid && !dup,
                    onClick = { onSetDefault(key.trim(), value) },
                    modifier = Modifier.padding(top = 2.dp)
                ) {
                    Icon(Icons.Default.Star, null, Modifier.size(15.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("将当前值设为默认值", fontSize = 12.sp)
                }
                if (originalIsStandard && keyChanged) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "提示：这是标准字段，改 key 后将按自定义字段处理，模板里的原占位符将不再匹配。",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = keyValid && !dup,
                onClick = {
                    onSaveAndMove(
                        key.trim(), value, alias.trim(),
                        if (targetGroup != currentGroup) targetGroup else null
                    )
                }
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

// ==================== 默认值管理弹窗 ====================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DefaultValuesDialog(
    typeLabel: String,
    entries: List<DefaultFields.DefaultFieldEntry>,
    builtin: Map<String, String>,
    initial: Map<String, String>,
    onDismiss: () -> Unit,
    onSave: (Map<String, String>) -> Unit
) {
    // 本地编辑：初始值 = 用户覆盖 → 内置默认 → 空
    val values = remember {
        mutableStateMapOf<String, String>().apply {
            entries.forEach { e -> put(e.key, initial[e.key] ?: builtin[e.key] ?: "") }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("默认值管理 · $typeLabel") },
        text = {
            Column {
                Text(
                    "只作用于「$typeLabel」，其他文书类型码各存一份。重置或新增字段时自动带出；过程时间 / 方式 / 内容对所有序号生效。",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        entries.forEach { e -> values[e.key] = builtin[e.key] ?: "" }
                    }) { Text("全部恢复内置", fontSize = 12.sp) }
                }
                HorizontalDivider()
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    var lastGroup: String? = null
                    entries.forEach { e ->
                        if (e.group != null && e.group != lastGroup) {
                            Text(
                                e.group,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                            )
                            lastGroup = e.group
                        }
                        val label = if (e.label == e.key) e.key else "${e.label}（${e.key}）"
                        OutlinedTextField(
                            value = values[e.key] ?: "",
                            onValueChange = { values[e.key] = it },
                            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.sp) },
                            singleLine = !e.long,
                            minLines = if (e.long) 2 else 1,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp),
                            shape = UI_RADIUS_MD
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                // 与内置值相同则不写入覆盖，覆盖表只存「与内置不同」的值
                val overrides = linkedMapOf<String, String>()
                entries.forEach { e ->
                    val v = (values[e.key] ?: "").trim()
                    if (v != (builtin[e.key] ?: "").trim()) overrides[e.key] = v
                }
                onSave(overrides)
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
