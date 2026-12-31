package com.wb.mdgw

import com.wb.mdgw.UI_ELEVATION_MED

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ============================================================
// 顶部声明：WebView 编辑收集项 + 解析函数
// 放在文件最前（在所有调用方之前），彻底解决 Unresolved reference。
// 之前放在文件末尾 / Composable 内部 / 局部函数都被 Kotlin 编译器某些
// 路径下误判为不可见。
// ============================================================
data class EditEntry(val blockIndex: Int, val row: Int, val col: Int, val text: String)

// 设计 token 复用 com.wb.mdgw.UiTokens 的公共令牌（UI_SECTION_RADIUS / UI_CARD_RADIUS /
// UI_BTN_RADIUS / UI_ACTION_HEIGHT），避免在各 tab 屏幕内重复定义（参见第8项 de-god）。

private const val DOCX_MIME =
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

/**
 * 整合后的「WORD」Tab：Markdown 编辑 → 一键转公文 → 预览 / 就地编辑 → 导出 Word · PDF。
 *
 * UI 参照「公众号」Tab 的骨架：
 *   顶部控制栏  -> 公文规范下拉 + 保存 + 撤销/重做 + 设置
 *   中部主体    -> 编辑 / 预览 两个子 Tab（无分屏，互斥显示）
 *   底部操作栏  -> 生成公文 / 存 Word / 转 PDF / 导入
 *   弹窗        -> 公文设置 / 导出结果 / 导出命名 / 草稿恢复 / 就地编辑
 *
 * 状态全部收敛到本屏：源 Markdown 与公文模型都在本地管理，无需跨页共享。
 */
private enum class SubView { EDIT, PREVIEW }

/** 旧版二进制 .doc（Word 97-2003），本应用只支持 .docx / 文本 */
private class LegacyWordException(val uri: Uri, val name: String) : Exception("legacy .doc")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WordScreen(
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    initialUri: Uri? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // ---------- 源 Markdown（TextFieldValue 承载正文与光标） ----------
    // 无外部文件时静默恢复上次暂存，方便离开后再编辑
    val restoredMd = remember {
        if (initialUri == null) DraftStore.load(context) else null
    }
    var fileName by remember { mutableStateOf(restoredMd?.name ?: "未命名.md") }
    var tfv by remember { mutableStateOf(TextFieldValue(restoredMd?.text ?: "")) }
    var showAi by remember { mutableStateOf(false) }
    var originalUri by remember { mutableStateOf<Uri?>(null) }
    var dirty by remember { mutableStateOf(restoredMd != null && restoredMd.text.isNotBlank()) }
    var fontSize by remember { mutableStateOf(SettingsStore.wordFontSize(context)) }
    var busy by remember { mutableStateOf(false) }
    var subView by remember { mutableStateOf(SubView.EDIT) }
    // 沉浸式布局：顶栏/底栏折叠状态与字号持久化，下次进入沿用上次的布局。
    var topExpanded by remember { mutableStateOf(SettingsStore.wordTopExpanded(context)) }
    var bottomExpanded by remember { mutableStateOf(SettingsStore.wordBottomExpanded(context)) }
    // 预览适配：适应屏宽（默认，字号清晰）/ 原版打印（A4 等比还原），以及全屏沉浸预览
    var previewFitMode by remember {
        mutableStateOf(if (SettingsStore.wordPreviewFitMode(context) == 1) PreviewFitMode.PRINT else PreviewFitMode.FIT_WIDTH)
    }
    var previewFullscreen by remember { mutableStateOf(SettingsStore.wordPreviewFullscreen(context)) }
    // 布局与字号变化即时落盘（IO 线程，不阻塞编辑）
    LaunchedEffect(fontSize) { withContext(Dispatchers.IO) { SettingsStore.saveWordFontSize(context, fontSize) } }
    LaunchedEffect(topExpanded) { withContext(Dispatchers.IO) { SettingsStore.saveWordTopExpanded(context, topExpanded) } }
    LaunchedEffect(bottomExpanded) { withContext(Dispatchers.IO) { SettingsStore.saveWordBottomExpanded(context, bottomExpanded) } }
    LaunchedEffect(previewFitMode) {
        withContext(Dispatchers.IO) {
            SettingsStore.saveWordPreviewFitMode(context, if (previewFitMode == PreviewFitMode.PRINT) 1 else 0)
        }
    }
    LaunchedEffect(previewFullscreen) {
        withContext(Dispatchers.IO) { SettingsStore.saveWordPreviewFullscreen(context, previewFullscreen) }
    }
    // 上次用于生成公文的源 Markdown；切到「预览」时若与当前不一致则自动重新生成
    var lastGenSource by remember { mutableStateOf("") }

    // 自动保存草稿（源 Markdown）
    var autoSaved by remember { mutableStateOf(restoredMd != null && restoredMd.text.isNotBlank()) }

    // 撤销 / 重做（仅源 Markdown 正文）
    val (initialMdUndo, initialMdRedo) = remember(context) {
        UndoHistoryStore.MdWordUndoStore.load(context)
            ?: (emptyList<UndoHistoryStore.MdUndoSnapshot>() to emptyList())
    }
    var undoStack by remember { mutableStateOf(initialMdUndo) }
    var redoStack by remember { mutableStateOf(initialMdRedo) }
    LaunchedEffect(undoStack, redoStack) {
        withContext(Dispatchers.IO) {
            UndoHistoryStore.MdWordUndoStore.save(context, undoStack, redoStack)
        }
    }

    // 跨编辑器（PPTX / 公众号）互传的 Markdown
    var incomingMd by remember { mutableStateOf<MarkdownExchange.Payload?>(null) }

    // 旧版 .doc 引导 + 最近打开
    var legacyDoc by remember { mutableStateOf<Pair<Uri, String>?>(null) }
    var wordRecent by remember {
        mutableStateOf(RecentFilesStore.list(context, RecentFile.KIND_WORD))
    }
    var recentHidden by remember { mutableStateOf(false) }

    // ---------- 公文模型（生成后预览 / 就地编辑 / 导出） ----------
    var govDoc by remember { mutableStateOf<GovDoc?>(null) }
    var govBusy by remember { mutableStateOf(false) }
    var sourceName by remember { mutableStateOf("") }
    var fidelityNotes by remember { mutableStateOf<List<String>>(emptyList()) }
    var editing by remember { mutableStateOf<EditTarget?>(null) }
    // 全文字段识别状态（打开 .docx 自动扫描 + 集中填写，未识别处仍可点击文字就地补改）
    var fieldOptions by remember { mutableStateOf(FieldScanOptions()) }
    var ignoredFieldIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var fieldsDialogOpen by remember { mutableStateOf(false) }
    val allDetectedFields = remember(govDoc, fieldOptions) {
        govDoc?.let { WordFieldScanner.scan(it, fieldOptions) }.orEmpty()
    }
    val detectedFields = remember(allDetectedFields, ignoredFieldIds) {
        allDetectedFields.filter { it.id !in ignoredFieldIds }
    }
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var findReplaceOpen by remember { mutableStateOf(false) }
    var findText by remember { mutableStateOf("") }
    var replaceText by remember { mutableStateOf("") }

    // 空白编辑态：无正文、未打开文件、无公文模型时，用于在编辑区展示「最近打开」
    val isBlankEditor = tfv.text.isBlank() && originalUri == null && govDoc == null

    // 公文撤销 / 重做（持久化版）
    //   - 当前态（govDoc）由 [GovDocDraftStore] 草稿承载；栈仅承载历史快照。
    //   - 启动时从 [UndoHistoryStore.GovUndoStore] 恢复，栈变化即异步落盘；
    //     与草稿配合，重启后用户可继续撤销/重做上次的工作。
    val (initialGovUndo, initialGovRedo) = remember(context) {
        UndoHistoryStore.GovUndoStore.load(context)
            ?: (emptyList<GovDoc?>() to emptyList<GovDoc?>())
    }
    var govUndoStack by remember { mutableStateOf(initialGovUndo) }
    var govRedoStack by remember { mutableStateOf(initialGovRedo) }
    val GOV_MAX_HISTORY = 40
    LaunchedEffect(govUndoStack, govRedoStack) {
        withContext(Dispatchers.IO) {
            UndoHistoryStore.GovUndoStore.save(context, govUndoStack, govRedoStack)
        }
    }
    var govDirty by remember { mutableStateOf(false) }
    var govAutoSaved by remember { mutableStateOf(false) }
    var govEditVersion by remember { mutableStateOf(0) }
    var showRestoreGov by remember { mutableStateOf(false) }
    var pendingGovDraft by remember { mutableStateOf<GovDoc?>(null) }
    // 恢复弹窗串行化：公文档案 > 互传草稿 > Markdown 草稿，一次只弹一个
    var govRestoreChecked by remember { mutableStateOf(false) }
    var exchangeChecked by remember { mutableStateOf(false) }

    // WebView 引用，用于导出前收集编辑内容
    var webView by remember { mutableStateOf<WebView?>(null) }

    // ---------- 公文设置（来自全局「设置」Tab，单一数据源，改动即时同步） ----------
    val selectedSpec by AppSettings.wordSpec.collectAsState()
    val smartQuotes by AppSettings.smartQuotes.collectAsState()
    val pageNumber by AppSettings.pageNumber.collectAsState()
    val titleFont by AppSettings.titleFont.collectAsState()
    val signRightChars by AppSettings.signRightChars.collectAsState()

    // ---------- 结果 / 导出弹窗 ----------
    var resultUri by remember { mutableStateOf<Uri?>(null) }
    var resultName by remember { mutableStateOf("") }
    var resultPath by remember { mutableStateOf("") }
    var resultIsPdf by remember { mutableStateOf(false) }
    var resultExt by remember { mutableStateOf("docx") }
    var showResult by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var exportName by remember { mutableStateOf("") }
    var pendingKind by remember { mutableStateOf("docx") }
    var showSaveDialog by remember { mutableStateOf(false) }
    var saveName by remember { mutableStateOf("") }
    var exportSuffix by remember { mutableStateOf("txt") }

    // ---------- 模板管理 ----------
    var showFormats by remember { mutableStateOf(false) }
    var showTemplates by remember { mutableStateOf(false) }
    var templates by remember { mutableStateOf<List<WordTemplate>>(emptyList()) }
    var showTemplateEdit by remember { mutableStateOf(false) }
    var templateEdit by remember { mutableStateOf<WordTemplate?>(null) }
    var templateName by remember { mutableStateOf("") }
    var templateExt by remember { mutableStateOf("md") }
    var templateContent by remember { mutableStateOf("") }

    val charCount = tfv.text.length
    val lineCount = if (tfv.text.isEmpty()) 0 else tfv.text.lineSequence().count()

    // ============================================================
    // 业务逻辑
    // ============================================================
    fun commitGov(next: GovDoc?) {
        if (next == govDoc) return
        govUndoStack = (govUndoStack + govDoc).takeLast(GOV_MAX_HISTORY)
        govRedoStack = emptyList()
        govDoc = next
    }
    fun govUndo() {
        if (govUndoStack.isEmpty()) return
        val prev = govUndoStack.last()
        govRedoStack = (govRedoStack + govDoc).takeLast(GOV_MAX_HISTORY)
        govUndoStack = govUndoStack.dropLast(1)
        govDoc = prev
    }
    fun govRedo() {
        if (govRedoStack.isEmpty()) return
        val next = govRedoStack.last()
        govUndoStack = (govUndoStack + govDoc).takeLast(GOV_MAX_HISTORY)
        govRedoStack = govRedoStack.dropLast(1)
        govDoc = next
    }

    /**
     * 把公文模型的就地编辑结果回写到 Markdown 源，保持两条内容线一致。
     * - 仅对「Markdown 源」文档生效（无 originalDocx）；打开 .docx 仍以原文件为唯一真源，
     *   其编辑区只读，不走这里。
     * - 回写后同步 lastGenSource，避免切回「预览」时用旧 Markdown 重新生成、覆盖就地编辑。
     * - 用 toMarkdown() 反导，配合 MdToGongwen 写入的 mdPrefix，标题层级 / 顶格 / 落款均保真。
     */
    fun syncMarkdownFromGov() {
        val d = govDoc ?: return
        if (d.originalDocx != null) return
        val md = d.toMarkdown()
        if (md == tfv.text) return
        undoStack = (undoStack + UndoHistoryStore.MdUndoSnapshot.of(tfv)).takeLast(60)
        redoStack = emptyList()
        tfv = TextFieldValue(md)
        lastGenSource = md
        dirty = true
        autoSaved = false
    }

    /** 长按「编辑」tab 快速清空：与撤销栈联动，误触可一键撤销恢复 */
    fun clearEditorKeepUndo() {
        if (busy || govBusy) return
        if (tfv.text.isEmpty()) return
        undoStack = (undoStack + UndoHistoryStore.MdUndoSnapshot.of(tfv)).takeLast(60)
        redoStack = emptyList()
        tfv = TextFieldValue("")
        dirty = true
        autoSaved = false
        scope.launch { snackbar.showSnackbar("已清空编辑器，可点撤销恢复") }
    }

    /** 常驻「新建空白」：清空编辑器 + 清文件名 + 清草稿 + 退出公文/原文件态，文本可撤销恢复 */
    fun newBlank() {
        if (busy || govBusy) return
        if (tfv.text.isNotBlank()) {
            undoStack = (undoStack + UndoHistoryStore.MdUndoSnapshot.of(tfv)).takeLast(60)
            redoStack = emptyList()
        }
        tfv = TextFieldValue("")
        fileName = "未命名.md"
        originalUri = null
        govDoc = null
        subView = SubView.EDIT
        dirty = false
        autoSaved = false
        recentHidden = true
        scope.launch {
            withContext(Dispatchers.IO) { DraftStore.clear(context) }
            snackbar.showSnackbar("已新建空白，可点撤销恢复文本")
        }
    }

    fun insertSnippet(s: MarkdownSnippets.Snippet) {
        if (busy || govBusy) return
        undoStack = (undoStack + UndoHistoryStore.MdUndoSnapshot.of(tfv)).takeLast(60)
        redoStack = emptyList()
        val r = MarkdownSnippets.apply(tfv.text, tfv.selection.start, tfv.selection.end, s)
        tfv = TextFieldValue(r.text, TextRange(r.caret))
        dirty = true
        autoSaved = false
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        redoStack = (redoStack + UndoHistoryStore.MdUndoSnapshot.of(tfv)).takeLast(60)
        val snap = undoStack.last()
        undoStack = undoStack.dropLast(1)
        tfv = UndoHistoryStore.MdUndoSnapshot.toTfv(snap)
        dirty = true
    }
    fun redo() {
        if (redoStack.isEmpty()) return
        undoStack = (undoStack + UndoHistoryStore.MdUndoSnapshot.of(tfv)).takeLast(60)
        val snap = redoStack.last()
        redoStack = redoStack.dropLast(1)
        tfv = UndoHistoryStore.MdUndoSnapshot.toTfv(snap)
        dirty = true
    }

    // ---------- 跨编辑器 Markdown 互传 ----------
    fun sendTo(target: String) {
        val overwritten = MarkdownExchange.send(context, MarkdownExchange.WORD, target, tfv.text)
        val msg = if (overwritten)
            "已发送（覆盖了之前发给${MarkdownExchange.sourceName(target)}的未导入内容），打开即可导入"
        else "已发送，打开${MarkdownExchange.sourceName(target)}即可导入"
        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
    }
    fun openImportExchange() {
        val p = MarkdownExchange.peek(context, MarkdownExchange.WORD)
        if (p != null && p.text.isNotBlank()) incomingMd = p
        else android.widget.Toast.makeText(context, "暂无可导入的内容", android.widget.Toast.LENGTH_SHORT).show()
    }
    fun applyIncoming(append: Boolean) {
        val p = incomingMd ?: return
        val merged = if (append) {
            val base = tfv.text.trimEnd()
            if (base.isEmpty()) p.text else "$base\n\n${p.text}"
        } else p.text
        tfv = TextFieldValue(merged, TextRange(merged.length))
        undoStack = emptyList(); redoStack = emptyList(); dirty = true; autoSaved = false
        MarkdownExchange.consume(context, MarkdownExchange.WORD)
        incomingMd = null
        subView = SubView.EDIT
    }

    // ---------- 打开文件（.docx / .md / .txt） ----------
    fun openFile(uri: Uri) {
        scope.launch {
            busy = true
            runCatching {
                FileUtils.persistRead(context, uri)
                withContext(Dispatchers.IO) {
                    val name = FileUtils.displayName(context, uri)
                    val lower = name.lowercase()
                    if (lower.endsWith(".docx") || lower.endsWith(".doc")) {
                        val bytes = FileUtils.readBytes(context, uri)
                        if (FileUtils.isLegacyDoc(bytes)) throw LegacyWordException(uri, name)
                        name to DocxReader.read(bytes, selectedSpec)
                    } else {
                        name to FileUtils.readText(context, uri)
                    }
                }
            }.onSuccess { (name, payload) ->
                RecentFilesStore.touch(
                    context, RecentFile.KIND_WORD, uri, name,
                    if (payload is GovDoc) "Word 文档" else "文本"
                )
                wordRecent = RecentFilesStore.list(context, RecentFile.KIND_WORD)
                recentHidden = false
                if (payload is GovDoc) {
                    val md = payload.toMarkdown()
                    commitGov(payload)
                    fidelityNotes = payload.originalDocx?.let { DocxFidelity.scan(it) } ?: emptyList()
                    fileName = name; sourceName = name
                    tfv = TextFieldValue(md); undoStack = emptyList(); redoStack = emptyList(); lastGenSource = md
                    originalUri = uri; dirty = false; autoSaved = false
                    govDirty = false; govAutoSaved = false
                    DraftStore.clear(context); GovDocDraftStore.clear(context); resultUri = null
                    subView = SubView.PREVIEW
                    // 打开 Word 文档：自动识别全文待填字段并默认弹出集中填写面板
                    fieldOptions = FieldScanOptions()
                    ignoredFieldIds = emptySet()
                    val foundFields = if (payload.originalDocx != null) WordFieldScanner.scan(payload) else emptyList()
                    fieldsDialogOpen = foundFields.isNotEmpty()
                    val extra = if (fidelityNotes.isNotEmpty()) "（含特殊内容，已原样保留）" else ""
                    val fieldTip = if (foundFields.isNotEmpty()) "，已识别 ${foundFields.size} 处待填字段" else ""
                    snackbar.showSnackbar("已打开：$name$extra$fieldTip，已生成对应 Markdown")
                } else {
                    val content = payload as String
                    fileName = name
                    tfv = TextFieldValue(content); undoStack = emptyList(); redoStack = emptyList()
                    originalUri = uri; dirty = false; autoSaved = false
                    DraftStore.clear(context); resultUri = null; govDoc = null
                    subView = SubView.EDIT
                    snackbar.showSnackbar("已打开：$name")
                }
            }.onFailure { e ->
                when (e) {
                    is LegacyWordException -> { legacyDoc = e.uri to e.name }
                    is SecurityException, is java.io.FileNotFoundException -> {
                        RecentFilesStore.remove(context, RecentFile.KIND_WORD, uri.toString())
                        wordRecent = RecentFilesStore.list(context, RecentFile.KIND_WORD)
                        snackbar.showSnackbar("文件已移动、删除或授权失效，请重新选择")
                    }
                    else -> snackbar.showSnackbar("打开失败：${e.message ?: "未知错误"}")
                }
            }
            busy = false
        }
    }

    val openPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let { openFile(it) }
    }

    // 应用入口（文件管理器分享/打开）传入的 initialUri 首次自动载入
    LaunchedEffect(initialUri) { initialUri?.let { openFile(it) } }

    /** 导出成功后登记到最近文件，避免「刚生成的文件找不到」 */
    fun recordExport(uri: Uri?, name: String, subtitle: String) {
        if (uri == null) return
        RecentFilesStore.touch(context, RecentFile.KIND_WORD, uri, name, subtitle)
        wordRecent = RecentFilesStore.list(context, RecentFile.KIND_WORD)
        recentHidden = false
    }

    fun doSave() {
        if (tfv.text.isEmpty() && originalUri == null && govDoc == null) {
            scope.launch { snackbar.showSnackbar("没有可保存的内容") }
            return
        }
        // Word 文档源：默认以 .docx 另存（原文件仅读权限，无法覆盖写回）
        val base = FileUtils.baseName(fileName).ifBlank { "未命名" }
        saveName = if (govDoc?.originalDocx != null) "$base.docx" else base
        showSaveDialog = true
    }

    fun performSave(name: String) {
        // 区分来源：Word 文档源以 .docx 另存（先将 WebView 就地编辑同步进公文模型再生成）；
        // Markdown 源保持原 .md 逻辑（可写回原文件或另存）。
        val isDocxSource = govDoc?.originalDocx != null
        val ext = if (isDocxSource) "docx" else "md"
        val clean = name.trim().ifBlank { "未命名" }
        val outName = if (clean.endsWith(".$ext", ignoreCase = true)) clean else "$clean.$ext"
        scope.launch {
            busy = true
            if (isDocxSource) {
                // 同步预览区 WebView 的就地编辑 → 生成新 docx 字节 → 另存（原文件只读，无法写回）
                val updated = govDoc
                val bytes = updated?.toDocx()
                if (bytes == null) {
                    busy = false; showSaveDialog = false
                    snackbar.showSnackbar("没有可导出的内容")
                    return@launch
                }
                val sf = FileUtils.saveToDownloads(context, outName, bytes, DOCX_MIME)
                resultUri = sf.uri; resultName = outName; resultPath = sf.displayPath; resultIsPdf = false
                recordExport(sf.uri, outName, "Word 文档")
                fileName = outName; dirty = false; autoSaved = false
                GovDocDraftStore.clear(context)
                busy = false; showSaveDialog = false
                snackbar.showSnackbar("已另存为 Word 文档：$outName")
            } else {
                var wroteBack = false
                if (originalUri != null && outName.equals(fileName, ignoreCase = true)) {
                    wroteBack = FileUtils.writeTextToUri(context, originalUri!!, tfv.text)
                }
                if (wroteBack) {
                    resultUri = originalUri; resultName = outName; resultPath = "已写回原文件"
                    recordExport(originalUri, outName, "文本")
                } else {
                    val sf = FileUtils.saveTextAsFile(context, outName, tfv.text)
                    resultUri = sf.uri; resultName = outName; resultPath = sf.displayPath
                    recordExport(sf.uri, outName, "文本")
                }
                fileName = outName; dirty = false; autoSaved = false
                DraftStore.clear(context)
                busy = false; showSaveDialog = false
                snackbar.showSnackbar(if (wroteBack) "已保存回原文件：$outName" else "已保存到 陈律文档/$outName")
            }
        }
    }

    fun doConvert() {
        scope.launch {
            if (tfv.text.isBlank()) { snackbar.showSnackbar("没有可转换的内容"); return@launch }
            busy = true
            runCatching {
                withContext(Dispatchers.IO) {
                    val gov = MdToGongwen.convert(
                        tfv.text,
                        AppSettings.currentWordOptions(context)
                    )
                    gov to (FileUtils.baseName(fileName).ifBlank { "公文" })
                }
            }.onSuccess { (gov, base) ->
                commitGov(gov)
                govDirty = false; govAutoSaved = false
                GovDocDraftStore.clear(context)
                busy = false
                // 无缝：生成后切到「预览」子页，直接看公文效果
                subView = SubView.PREVIEW
                snackbar.showSnackbar("已生成公文：${gov.title.ifBlank { base }}，规范：${selectedSpec.specName}")
            }.onFailure {
                busy = false
                snackbar.showSnackbar("转换失败：${it.message ?: "未知错误"}")
            }
        }
    }

    // ---------- 公文：就地编辑 / 检索（打开由统一 openFile 处理） ----------
    LaunchedEffect(Unit) {
        if (initialUri == null && govDoc == null && !GovDocDraftSession.handled) {
            GovDocDraftSession.handled = true
            GovDocDraftStore.load(context)?.let { g -> pendingGovDraft = g; showRestoreGov = true }
        }
        govRestoreChecked = true
    }
    // 互传草稿：等公文档案弹窗处理完再检测，避免两个恢复弹窗叠加；只检测一次
    LaunchedEffect(govRestoreChecked, showRestoreGov) {
        if (!govRestoreChecked || showRestoreGov || exchangeChecked) return@LaunchedEffect
        exchangeChecked = true
        delay(300) // 给上一个弹窗的关闭动画留出时间
        MarkdownExchange.pendingFor(context, MarkdownExchange.WORD)?.let { incomingMd = it }
    }
    LaunchedEffect(restoredMd) {
        if (restoredMd != null && restoredMd.text.isNotBlank()) {
            snackbar.showSnackbar("已恢复上次暂存的 Markdown，可继续编辑")
        }
    }
    // Markdown 防抖自动暂存：停顿 1.5s 落盘，离开页面时立即再写一次
    LaunchedEffect(tfv.text, fileName, dirty) {
        if (!dirty) return@LaunchedEffect
        delay(1500)
        if (tfv.text.isBlank()) {
            DraftStore.clear(context)
            autoSaved = false
        } else {
            withContext(Dispatchers.IO) { DraftStore.save(context, fileName, tfv.text) }
            autoSaved = true
        }
    }
    val stashDirty by rememberUpdatedState(dirty)
    val stashName by rememberUpdatedState(fileName)
    val stashText by rememberUpdatedState(tfv.text)
    val lifecycleOwner = LocalLifecycleOwner.current
    fun stashNow() {
        if (tfv.text.isBlank()) {
            scope.launch { snackbar.showSnackbar("没有可暂存的内容") }
            return
        }
        DraftStore.save(context, fileName, tfv.text)
        autoSaved = true
        scope.launch { snackbar.showSnackbar("已暂存，下次进入可继续编辑") }
    }
    // 公文防抖自动保存
    LaunchedEffect(govEditVersion) {
        if (govEditVersion == 0 || !govDirty) return@LaunchedEffect
        delay(1500)
        govDoc?.let { GovDocDraftStore.save(context, it) }
        govAutoSaved = true
    }

    fun runsOf(t: EditTarget): List<TextRun> {
        val d = govDoc ?: return emptyList()
        val b = d.blocks.getOrNull(t.blockIndex) ?: return emptyList()
        return when {
            b is Block.Para -> b.runs
            b is Block.Table && t.row >= 0 -> (b.rows.getOrNull(t.row)?.getOrNull(t.col) ?: emptyList())
            else -> emptyList()
        }
    }
    fun startEdit(t: EditTarget) { editing = t }
    fun applyEditSingle(fullText: String) {
        val d = govDoc ?: return
        val t = editing ?: return
        val blocks = d.blocks.toMutableList()
        val newEdits = mutableSetOf<EditTarget>()
        when (val b = blocks.getOrNull(t.blockIndex)) {
            is Block.Para -> {
                val dist = distributeRunsRespectingFormat(b.runs, fullText)
                val newRuns = b.runs.mapIndexed { k, r -> r.copy(text = dist[k]) }
                blocks[t.blockIndex] = Block.Para(newRuns, b.props)
                newRuns.indices.forEach { newEdits += EditTarget(t.blockIndex, runIndex = it) }
            }
            is Block.Table -> {
                if (t.row < 0) return
                val cell = b.rows.getOrNull(t.row)?.getOrNull(t.col) ?: return
                val dist = distributeRunsRespectingFormat(cell, fullText)
                val newCell = cell.mapIndexed { k, r -> r.copy(text = dist[k]) }
                val newRows = b.rows.mapIndexed { ri, row -> if (ri != t.row) row else row.mapIndexed { ci, c -> if (ci != t.col) c else newCell } }
                blocks[t.blockIndex] = Block.Table(newRows)
                newCell.indices.forEach { newEdits += EditTarget(t.blockIndex, t.row, t.col, runIndex = it) }
            }
            null -> return
        }
        commitGov(d.copy(blocks = blocks, edits = d.edits + newEdits))
        govDirty = true; govAutoSaved = false; govEditVersion++; editing = null
        syncMarkdownFromGov()
    }
    fun applyEditGroups(groupTexts: List<String>) {
        val d = govDoc ?: return
        val t = editing ?: return
        val runs = runsOf(t)
        val groups = groupRuns(runs)
        if (groupTexts.size != groups.size) return
        val newRunTexts = MutableList(runs.size) { "" }
        for ((gi, g) in groups.withIndex()) {
            val lens = g.runIndices.map { runs[it].text.length }
            val counts = proportionalSplit(lens, groupTexts[gi].length)
            var cursor = 0
            for ((j, idx) in g.runIndices.withIndex()) {
                val end = (cursor + counts[j]).coerceAtMost(groupTexts[gi].length)
                newRunTexts[idx] = groupTexts[gi].substring(cursor, end)
                cursor = end
            }
            if (cursor < groupTexts[gi].length) {
                val lastIdx = g.runIndices.last()
                newRunTexts[lastIdx] = newRunTexts[lastIdx] + groupTexts[gi].substring(cursor)
            }
        }
        val blocks = d.blocks.toMutableList()
        val newEdits = mutableSetOf<EditTarget>()
        when (val b = blocks.getOrNull(t.blockIndex)) {
            is Block.Para -> {
                val newRuns = b.runs.mapIndexed { k, r -> r.copy(text = newRunTexts[k]) }
                blocks[t.blockIndex] = Block.Para(newRuns, b.props)
                newRuns.indices.forEach { newEdits += EditTarget(t.blockIndex, runIndex = it) }
            }
            is Block.Table -> {
                if (t.row < 0) return
                val cell = b.rows.getOrNull(t.row)?.getOrNull(t.col) ?: return
                val newCell = cell.mapIndexed { k, r -> r.copy(text = newRunTexts[k]) }
                val newRows = b.rows.mapIndexed { ri, row -> if (ri != t.row) row else row.mapIndexed { ci, c -> if (ci != t.col) c else newCell } }
                blocks[t.blockIndex] = Block.Table(newRows)
                newCell.indices.forEach { newEdits += EditTarget(t.blockIndex, t.row, t.col, runIndex = it) }
            }
            null -> return
        }
        commitGov(d.copy(blocks = blocks, edits = d.edits + newEdits))
        govDirty = true; govAutoSaved = false; govEditVersion++; editing = null
        syncMarkdownFromGov()
    }

    fun startExport(kind: String) {
        // 文本类导出（md / txt / 自定义后缀）：内容来自源 Markdown，无需先生成公文
        if (kind == "md" || kind == "txt" || kind == "custom") {
            if (tfv.text.isBlank()) { scope.launch { snackbar.showSnackbar("没有可导出的内容，请先输入 Markdown") }; return }
            pendingKind = kind
            exportName = FileUtils.baseName(fileName).ifBlank { "文档" }
            showExportDialog = true
            return
        }
        val d = govDoc ?: return
        if (d.blocks.isEmpty()) { scope.launch { snackbar.showSnackbar("没有可导出的内容") }; return }
        pendingKind = kind
        exportName = FileUtils.baseName(d.title).ifBlank { "公文" }
        showExportDialog = true
    }

    /** 全局查找替换：在每个 run 内做文本替换（不跨 run），返回替换次数。 */
    fun findReplace(find: String, replace: String): Int {
        val d = govDoc ?: return 0
        if (find.isEmpty()) return 0
        var count = 0
        fun repl(runs: List<TextRun>): List<TextRun> = runs.map { r ->
            val replaced = r.text.replace(find, replace)
            if (replaced != r.text) { count++; r.copy(text = replaced) } else r
        }
        val newBlocks = d.blocks.map { b ->
            when (b) {
                is Block.Para -> Block.Para(repl(b.runs), b.props)
                is Block.Table -> Block.Table(b.rows.map { row -> row.map { repl(it) } })
            }
        }
        if (count > 0) {
            commitGov(d.copy(blocks = newBlocks, formatTouched = true))
            govDirty = true; govAutoSaved = false; govEditVersion++
            syncMarkdownFromGov()
        }
        return count
    }

    /**
     * 「预览」即自动生成公文：切到预览子页时，若源 Markdown 非空且与上次生成不一致，
     * 则后台把当前 Markdown 转为公文模型并刷新预览；已是最新则直接显示（保留就地编辑）。
     */
    fun switchToPreview() {
        subView = SubView.PREVIEW
        // 打开的 Word 文档：以原文件为唯一真源，就地编辑即可 100% 保留原字体 / 下划线 / 表格。
        // 禁止用编辑区 Markdown 重建公文——那会丢掉原文档的字体与样式（导出改走 DocxWriter 重建）。
        if (govDoc?.originalDocx != null) return
        if (tfv.text.isBlank()) return
        if (govDoc != null && tfv.text == lastGenSource) return  // 已是最新，无需重生成
        scope.launch {
            busy = true
            runCatching {
                withContext(Dispatchers.IO) {
                    MdToGongwen.convert(
                        tfv.text,
                        AppSettings.currentWordOptions(context)
                    )
                }
            }.onSuccess { gov ->
                commitGov(gov)
                govDirty = false; govAutoSaved = false
                GovDocDraftStore.clear(context)
                lastGenSource = tfv.text
                busy = false
            }.onFailure {
                busy = false
                snackbar.showSnackbar("生成失败：${it.message ?: "未知错误"}")
            }
        }
    }

    /**
     * 「转PDF」：优先用已生成的公文；若预览区还没有公文，则先从当前 Markdown 生成再导出 PDF，
     * 保证按钮始终可用（不再灰显）。
     */
    /**
     * 「导出DOCX」：优先用已生成的公文；若预览区还没有公文，则先从当前 Markdown 生成再导出 DOCX，
     * 保证按钮始终可用（不再灰显），与「转PDF」行为一致。
     */
    fun exportDocx() {
        if (tfv.text.isBlank()) {
            scope.launch { snackbar.showSnackbar("没有可导出的内容，请先输入 Markdown 或生成公文") }
            return
        }
        if (govDoc != null) { startExport("docx"); return }
        scope.launch {
            busy = true
            runCatching {
                withContext(Dispatchers.IO) {
                    MdToGongwen.convert(
                        tfv.text,
                        AppSettings.currentWordOptions(context)
                    )
                }
            }.onSuccess { gov ->
                commitGov(gov)
                govDirty = false; govAutoSaved = false
                GovDocDraftStore.clear(context)
                busy = false
                subView = SubView.PREVIEW
                startExport("docx")
            }.onFailure {
                busy = false
                snackbar.showSnackbar("生成失败：${it.message ?: "未知错误"}")
            }
        }
    }

    fun exportPdf() {
        if (tfv.text.isBlank()) {
            scope.launch { snackbar.showSnackbar("没有可导出的内容，请先输入 Markdown 或生成公文") }
            return
        }
        if (govDoc != null) { startExport("pdf"); return }
        scope.launch {
            busy = true
            runCatching {
                withContext(Dispatchers.IO) {
                    MdToGongwen.convert(
                        tfv.text,
                        AppSettings.currentWordOptions(context)
                    )
                }
            }.onSuccess { gov ->
                commitGov(gov)
                govDirty = false; govAutoSaved = false
                GovDocDraftStore.clear(context)
                busy = false
                subView = SubView.PREVIEW
                startExport("pdf")
            }.onFailure {
                busy = false
                snackbar.showSnackbar("生成失败：${it.message ?: "未知错误"}")
            }
        }
    }

    fun doExport(kind: String, name: String? = null, customExt: String? = null) {
        scope.launch {
            // 文本类导出（md / txt / 自定义后缀）：源 Markdown 原样写入，mime 由 saveTextAsFile 自动判断
            if (kind == "md" || kind == "txt" || kind == "custom") {
                if (tfv.text.isBlank()) { snackbar.showSnackbar("没有可导出的内容"); return@launch }
                govBusy = true
                runCatching {
                    withContext(Dispatchers.IO) {
                        val ext = when (kind) {
                            "md" -> "md"
                            "txt" -> "txt"
                            else -> customExt?.trim()?.trimStart('.')?.ifBlank { "txt" } ?: "txt"
                        }
                        val clean = (name?.trim()?.ifBlank { null } ?: FileUtils.baseName(fileName).ifBlank { "文档" })
                        val outName = if (clean.endsWith(".$ext", ignoreCase = true)) clean else "$clean.$ext"
                        val sf = FileUtils.saveTextAsFile(context, outName, tfv.text)
                        Triple(sf, outName, ext)
                    }
                }.onSuccess { (sf, outName, ext) ->
                    resultUri = sf.uri; resultName = outName; resultPath = sf.displayPath
                    resultIsPdf = false; resultExt = ext; showResult = true
                    recordExport(sf.uri, outName, "文本")
                    snackbar.showSnackbar("已导出：$outName")
                }.onFailure { snackbar.showSnackbar("导出失败：${it.message ?: "未知错误"}") }
                govBusy = false
                return@launch
            }
            val d = govDoc
            if (d == null) { snackbar.showSnackbar("没有可导出的内容"); return@launch }
            if (d.blocks.isEmpty()) { snackbar.showSnackbar("没有可导出的内容"); return@launch }
            govBusy = true
            runCatching {
                withContext(Dispatchers.IO) {
                    val ext = if (kind == "pdf") "pdf" else "docx"
                    val clean = (name?.trim()?.ifBlank { null } ?: FileUtils.baseName(d.title).ifBlank { "公文" })
                    val outName = if (clean.endsWith(".$ext", ignoreCase = true)) clean else "$clean.$ext"
                    if (kind == "pdf") Triple(d.toPdf(), outName, FileUtils.PDF_MIME)
                    else Triple(d.toDocx(), outName, DOCX_MIME)
                }
            }.onSuccess { (bytes, outName, mime) ->
                val sf = FileUtils.saveToDownloads(context, outName, bytes, mime)
                resultUri = sf.uri; resultName = outName; resultPath = sf.displayPath
                resultIsPdf = kind == "pdf"; resultExt = if (kind == "pdf") "pdf" else "docx"; showResult = true
                recordExport(sf.uri, outName, if (kind == "pdf") "PDF" else "Word 文档")
                GovDocDraftStore.clear(context)
                govDirty = false; govAutoSaved = false
                snackbar.showSnackbar("已导出：$outName")
            }.onFailure { snackbar.showSnackbar("导出失败：${it.message ?: "未知错误"}") }
            govBusy = false
        }
    }
    fun openOrShare(open: Boolean) {
        val uri = resultUri ?: return
        val mime = when {
            resultIsPdf -> FileUtils.PDF_MIME
            resultExt == "docx" || resultExt == "doc" -> DOCX_MIME
            resultExt == "md" -> "text/markdown"
            else -> "text/plain"
        }
        runCatching { context.startActivity(if (open) FileUtils.openIntent(uri, mime) else FileUtils.shareIntent(uri, resultName, mime)) }
            .onFailure { scope.launch { snackbar.showSnackbar("操作失败：${it.message ?: "未知错误"}") } }
    }

    // ---------- 模板管理 ----------
    fun openTemplates() {
        templates = WordTemplateStore.load(context)
        showTemplates = true
    }

    /** 把模板内容插入到当前光标处（复用格式片段插入算法） */
    fun applyTemplate(t: WordTemplate) {
        if (busy || govBusy) return
        insertSnippet(MarkdownSnippets.Snippet(t.id, t.name, t.content, t.content.length))
    }

    fun newBlankTemplate() {
        templateEdit = null
        templateName = "新模板"
        templateExt = "md"
        templateContent = ""
        showTemplates = false
        showTemplateEdit = true
    }

    /** 把当前编辑区内容存为模板 */
    fun saveCurrentAsTemplate() {
        if (tfv.text.isBlank()) { scope.launch { snackbar.showSnackbar("当前没有内容可存为模板") }; return }
        templateEdit = null
        templateName = FileUtils.baseName(fileName).ifBlank { "模板" }
        templateExt = if (fileName.lowercase().endsWith(".txt")) "txt" else "md"
        templateContent = tfv.text
        showTemplates = false
        showTemplateEdit = true
    }

    fun editTemplate(t: WordTemplate) {
        templateEdit = t
        templateName = t.name
        templateExt = t.ext
        templateContent = t.content
        showTemplates = false
        showTemplateEdit = true
    }

    fun deleteTemplate(t: WordTemplate) {
        templates = templates.filterNot { it.id == t.id }
        WordTemplateStore.save(context, templates)
    }

    fun saveTemplate() {
        val name = templateName.trim().ifBlank { "未命名模板" }
        val list = templates.toMutableList()
        val edit = templateEdit
        if (edit != null) {
            val idx = list.indexOfFirst { it.id == edit.id }
            if (idx >= 0) list[idx] = WordTemplate(edit.id, name, templateExt, templateContent, System.currentTimeMillis())
        } else {
            list.add(WordTemplate(java.util.UUID.randomUUID().toString(), name, templateExt, templateContent, System.currentTimeMillis()))
        }
        templates = list
        WordTemplateStore.save(context, list)
        showTemplateEdit = false
        showTemplates = true
    }

    // ============================================================
    // 主布局：参照「公众号」Tab 的 Scaffold 骨架
    // ============================================================
    // 全屏沉浸预览：顶/底工具栏与切换条全部让位，文档占满整屏
    // Word 来源下编辑页同样按打印效果显示，故两种 tab 均可沉浸
    val immersive = previewFullscreen &&
        (subView == SubView.PREVIEW || govDoc?.originalDocx != null)
    BackHandler(enabled = immersive) { previewFullscreen = false }
    Scaffold(
        topBar = {
            AnimatedVisibility(
                visible = !immersive && topExpanded,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                WordToolbar(
                    onSave = { doSave() },
                    onUndo = { undo() },
                    canUndo = undoStack.isNotEmpty(),
                    onRedo = { redo() },
                    canRedo = redoStack.isNotEmpty(),
                    onFormats = { showFormats = true }
                )
            }
        },
        bottomBar = {
            AnimatedVisibility(
                visible = !immersive && bottomExpanded,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                WordActionBar(
                    onAi = { showAi = true },
                    onOpen = { openPicker.launch(arrayOf("text/markdown", "text/x-markdown", "text/plain", DOCX_MIME, "application/octet-stream", "*/*")) },
                    onStash = { stashNow() },
                    onNewBlank = { newBlank() },
                    onExportDocx = { exportDocx() },
                    onExportPdf = { exportPdf() },
                    onExportText = { startExport(it) },
                    onSendTo = { sendTo(it) },
                    onImportExchange = { openImportExchange() }
                )
            }
        }
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(if (immersive) PaddingValues(0.dp) else pad)) {
        Column(Modifier.fillMaxSize()) {
            // 常驻切换条：折叠顶栏开关 + 编辑/预览 + 折叠底栏开关（唯一常驻控件）
            if (!immersive) {
                EditPreviewBar(
                    selectedIndex = subView.ordinal,
                    onSelect = { i ->
                        if (i == SubView.PREVIEW.ordinal) switchToPreview() else subView = SubView.EDIT
                    },
                    topExpanded = topExpanded,
                    onToggleTop = { topExpanded = !topExpanded },
                    bottomExpanded = bottomExpanded,
                    onToggleBottom = { bottomExpanded = !bottomExpanded },
                    onHome = onBack,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                    onLongEdit = { clearEditorKeepUndo() }
                )
            }

            Box(Modifier.fillMaxSize().weight(1f)) {
                // Word 来源：编辑与预览统一显示实际打印版面（点段落 / 表格就地改字，
                // 编辑结果按原样式回显），不再切到割裂的只读纯文本源。
                // 用固定 PREVIEW 渲染槽，切「编辑 / 预览」不会销毁重建 WebView。
                val renderView = if (govDoc?.originalDocx != null) SubView.PREVIEW else subView
                when (renderView) {
                    SubView.EDIT -> MdEditorPane(
                        tfv = tfv,
                        fontSize = fontSize,
                        onFontSizeChange = { fontSize = it },
                        onChange = { newTfv ->
                            if (newTfv.text != tfv.text) {
                                undoStack = (undoStack + UndoHistoryStore.MdUndoSnapshot.of(tfv)).takeLast(60)
                                redoStack = emptyList()
                            }
                            tfv = newTfv; dirty = true; autoSaved = false
                        },
                        onInsert = { insertSnippet(it) },
                        onUndo = { undo() },
                        canUndo = undoStack.isNotEmpty(),
                        onRedo = { redo() },
                        canRedo = redoStack.isNotEmpty(),
                        onClear = {
                            tfv = TextFieldValue(""); undoStack = emptyList(); redoStack = emptyList()
                            dirty = true; autoSaved = false
                        },
                        onTemplates = { openTemplates() },
                        // 打开 .docx 后源仅供查看：编辑区只读，引导到预览页就地编辑以保留原字体样式。
                        title = if (govDoc?.originalDocx != null) "Word 原文（只读）" else "Markdown 源",
                        hint = if (govDoc?.originalDocx != null)
                            "Word 原文仅供查看；请切到「预览」页点击段落或表格修改文字，改动会保留原字体样式"
                        else if (autoSaved) "已自动暂存，可随时再编辑" else "切到「预览」即自动生成公文",
                        toolbarExpanded = topExpanded,
                        readOnly = govDoc?.originalDocx != null
                    )
                    SubView.PREVIEW -> PaperPreview(
                        doc = govDoc,
                        busy = busy,
                        searchOpen = searchOpen,
                        query = query,
                        onQueryChange = { query = it },
                        onToggleSearch = {
                            if (searchOpen) { searchOpen = false; query = "" } else searchOpen = true
                        },
                        onCloseDoc = {
                            // 关闭文档时立即销毁旧 WebView，释放 HTML/CSS 解析占用的内存
                            safeDestroyWebView(webView); webView = null
                            commitGov(null); resultUri = null; fidelityNotes = emptyList(); lastGenSource = ""
                            fieldOptions = FieldScanOptions(); ignoredFieldIds = emptySet(); fieldsDialogOpen = false
                        },
                        fidelityNotes = fidelityNotes,
                        onDismissFidelity = { fidelityNotes = emptyList() },
                        onStartEdit = { startEdit(it) },
                        onWebViewReady = { webView = it },
                        fitMode = previewFitMode,
                        onToggleFitMode = {
                            previewFitMode = if (previewFitMode == PreviewFitMode.FIT_WIDTH)
                                PreviewFitMode.PRINT else PreviewFitMode.FIT_WIDTH
                        },
                        immersive = immersive,
                        onToggleImmersive = { previewFullscreen = !previewFullscreen },
                        detectedFieldsCount = detectedFields.size,
                        onOpenFields = { fieldsDialogOpen = true }
                    )
                }

                // 空白编辑态：在编辑区覆盖「最近打开」，点「新建空白」或打开文件后隐藏
                if (isBlankEditor && subView == SubView.EDIT && !recentHidden && wordRecent.isNotEmpty()) {
                    Surface(
                        Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        Column(
                            Modifier.fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "最近打开",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 16.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { recentHidden = true }) {
                                    Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("新建空白")
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            RecentFilesSection(
                                items = wordRecent,
                                onOpen = { rf -> runCatching { openFile(Uri.parse(rf.uri)) } },
                                onRemove = { rf ->
                                    RecentFilesStore.remove(context, RecentFile.KIND_WORD, rf.uri)
                                    wordRecent = RecentFilesStore.list(context, RecentFile.KIND_WORD)
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }
        // 全屏沉浸态：右上角悬浮小按钮，随时恢复工具栏 / 打开待填字段
        if (immersive) {
            Row(
                Modifier.align(Alignment.TopEnd).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (detectedFields.isNotEmpty()) {
                    Surface(
                        onClick = { fieldsDialogOpen = true },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                        shadowElevation = 3.dp
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Edit, null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(4.dp))
                            Text("待填 ${detectedFields.size}", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                Surface(
                    onClick = { previewFullscreen = false },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                    shadowElevation = 3.dp,
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.FullscreenExit, "退出全屏预览", modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
        }
    }

    // ---------- 切到后台立即暂存 + WebView 释放 ----------
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && stashDirty && stashText.isNotBlank()) {
                DraftStore.save(context, stashName, stashText)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (stashDirty && stashText.isNotBlank()) DraftStore.save(context, stashName, stashText)
            safeDestroyWebView(webView); webView = null
        }
    }

    // ---------- AI 润色 ----------
    if (showAi) {
        com.wb.mdgw.ai.AiInvokeSheet(
            title = com.wb.mdgw.ai.AiModulePresets.WORD.title,
            contextText = tfv.text,
            systemPrompt = com.wb.mdgw.ai.AiModulePresets.WORD.systemPrompt,
            quickPrompts = com.wb.mdgw.ai.AiModulePresets.WORD.quickPrompts,
            onApply = { text -> tfv = TextFieldValue(text) },
            onDismiss = { showAi = false }
        )
    }

    // ---------- 排版方案库 ----------
    if (showFormats) {
        WordFormatScreen(onBack = { showFormats = false })
    }

    // ---------- 导出命名 ----------
    if (showExportDialog) {
        ExportNameDialog(
            kind = pendingKind,
            name = exportName,
            suffix = exportSuffix,
            onNameChange = { exportName = it },
            onSuffixChange = { exportSuffix = it },
            onConfirm = { k, n, c -> showExportDialog = false; doExport(k, n, c) },
            onDismiss = { showExportDialog = false }
        )
    }

    // ---------- 导出结果 ----------
    ExportResultDialog(
        visible = showResult && resultUri != null,
        onDismiss = { showResult = false },
        title = when {
            resultIsPdf -> "PDF 已生成"
            resultExt == "docx" || resultExt == "doc" -> "Word 已生成"
            resultExt == "md" -> "Markdown 已导出"
            resultExt == "txt" -> "纯文本已导出"
            else -> "文件已导出"
        },
        fileName = resultName,
        savePath = resultPath,
        fileIcon = when {
            resultIsPdf -> Icons.Default.PictureAsPdf
            resultExt == "docx" || resultExt == "doc" -> Icons.Default.Description
            else -> Icons.Default.Article
        },
        onOpen = { openOrShare(open = true) },
        onShare = { openOrShare(open = false) }
    )

    // ---------- 模板管理（列表） ----------
    if (showTemplates) {
        TemplateListDialog(
            templates = templates,
            onApply = { applyTemplate(it) },
            onEdit = { editTemplate(it) },
            onDelete = { deleteTemplate(it) },
            onSaveCurrent = { saveCurrentAsTemplate() },
            onNewBlank = { newBlankTemplate() },
            onDismiss = { showTemplates = false }
        )
    }

    // ---------- 模板管理（新建 / 编辑） ----------
    if (showTemplateEdit) {
        TemplateEditDialog(
            editing = templateEdit,
            name = templateName,
            content = templateContent,
            ext = templateExt,
            onNameChange = { templateName = it },
            onContentChange = { templateContent = it },
            onExtChange = { templateExt = it },
            onSave = { saveTemplate() },
            onDismiss = { showTemplateEdit = false; showTemplates = true }
        )
    }

    // ---------- 保存 命名 ----------
    if (showSaveDialog) {
        SaveNameDialog(
            name = saveName,
            isDocxSource = govDoc != null && govDoc?.originalDocx != null,
            hasOriginalUri = originalUri != null,
            onNameChange = { saveName = it },
            onConfirm = { performSave(it) },
            onDismiss = { showSaveDialog = false }
        )
    }

    // ---------- 旧版 .doc 引导 ----------
    val legacy = legacyDoc
    if (legacy != null) {
        AlertDialog(
            onDismissRequest = { legacyDoc = null },
            title = { Text("旧版 .doc 格式") },
            text = {
                Text("该文件是旧版 Word 97-2003（.doc）格式，本应用仅支持 .docx 与文本。\n\n请用 WPS/Word 打开后「另存为 .docx」，再重新打开。")
            },
            confirmButton = {
                TextButton(onClick = {
                    val (u, n) = legacy
                    legacyDoc = null
                    FileUtils.openExternally(context, u, n)
                }) { Text("用 WPS 打开") }
            },
            dismissButton = {
                TextButton(onClick = { legacyDoc = null }) { Text("知道了") }
            }
        )
    }

    // ---------- 公文草稿恢复 ----------
    if (showRestoreGov && pendingGovDraft != null) {
        GovDraftRestoreDialog(
            draft = pendingGovDraft!!,
            onRestore = {
                commitGov(it)
                govDirty = true
                govAutoSaved = false
                govEditVersion++
                showRestoreGov = false
                pendingGovDraft = null
            },
            onDiscard = {
                GovDocDraftStore.clear(context)
                govDirty = false
                govAutoSaved = false
                showRestoreGov = false
                pendingGovDraft = null
            }
        )
    }

    // ---------- 全文待填字段集中填写面板 ----------
    if (fieldsDialogOpen && govDoc != null) {
        WordFieldsDialog(
            fields = detectedFields,
            options = fieldOptions,
            onOptionsChange = { fieldOptions = it },
            onRescan = {
                ignoredFieldIds = emptySet()
                val n = govDoc?.let { WordFieldScanner.scan(it, fieldOptions).size } ?: 0
                scope.launch { snackbar.showSnackbar("已重新识别 $n 处待填字段") }
            },
            onIgnore = { ignoredFieldIds = ignoredFieldIds + it },
            onRestoreIgnored = { ignoredFieldIds = emptySet() },
            ignoredCount = allDetectedFields.size - detectedFields.size,
            onEditParagraph = { t -> fieldsDialogOpen = false; startEdit(t) },
            onSave = { values ->
                val d = govDoc
                if (d != null) {
                    val next = WordFieldEditor.applyFields(d, values, fieldOptions, ignoredFieldIds)
                    if (next != d) {
                        commitGov(next)
                        govDirty = true; govAutoSaved = false; govEditVersion++
                        syncMarkdownFromGov()
                        scope.launch { snackbar.showSnackbar("已保存字段修改") }
                    }
                }
                fieldsDialogOpen = false
            },
            onDismiss = { fieldsDialogOpen = false }
        )
    }

    // ---------- 就地编辑弹窗 ----------
    if (editing != null) {
        InPlaceEditDialog(
            target = editing!!,
            runs = runsOf(editing!!),
            onApplySingle = { applyEditSingle(it) },
            onApplyGroups = { applyEditGroups(it) },
            onOpenFindReplace = { editing = null; findReplaceOpen = true },
            onDismiss = { editing = null }
        )
    }

    // ---------- 全局查找替换 ----------
    if (findReplaceOpen) {
        FindReplaceDialog(
            findText = findText,
            replaceText = replaceText,
            onFindChange = { findText = it },
            onReplaceChange = { replaceText = it },
            onReplaceAll = { f, r ->
                val n = findReplace(f, r)
                findReplaceOpen = false
                scope.launch { snackbar.showSnackbar(if (n > 0) "已替换 $n 处" else "未找到：$f") }
            },
            onDismiss = { findReplaceOpen = false }
        )
    }

    // ---------- 跨编辑器导入 Markdown ----------
    incomingMd?.let { p ->
        MarkdownExchangeDialog(
            sourceName = MarkdownExchange.sourceName(p.source),
            onReplace = { applyIncoming(false) },
            onAppend = { applyIncoming(true) },
            onDismiss = { MarkdownExchange.consume(context, MarkdownExchange.WORD); incomingMd = null }
        )
    }
}

// ============================================================
// 顶部控制栏（参照公众号：紧凑一行，左标题 + 右操作图标）
// ============================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WordToolbar(
    onSave: () -> Unit,
    onUndo: () -> Unit,
    canUndo: Boolean,
    onRedo: () -> Unit,
    canRedo: Boolean,
    onFormats: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = UI_SPACE_CARD, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = CircleShape, modifier = Modifier.size(36.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Description, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.width(UI_SPACE_CARD))
        Column(Modifier.padding(vertical = 2.dp)) {
            Text("WORD", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary, letterSpacing = 1.sp)
            Text("Markdown 一键转公文", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.weight(1f))
        FilledTonalIconButton(onClick = onFormats, modifier = Modifier.size(38.dp)) {
            Icon(Icons.Default.Tune, contentDescription = "排版方案", modifier = Modifier.size(19.dp))
        }
        FilledTonalIconButton(onClick = onSave, modifier = Modifier.size(38.dp)) {
            Icon(Icons.Default.Save, contentDescription = "保存", modifier = Modifier.size(19.dp))
        }
        FilledTonalIconButton(onClick = onUndo, enabled = canUndo, modifier = Modifier.size(38.dp)) {
            Icon(Icons.Default.Undo, contentDescription = "撤销", modifier = Modifier.size(19.dp))
        }
        FilledTonalIconButton(onClick = onRedo, enabled = canRedo, modifier = Modifier.size(38.dp)) {
            Icon(Icons.Default.Redo, contentDescription = "重做", modifier = Modifier.size(19.dp))
        }
    }
}

// ============================================================
// 底部操作栏：图标在上、文字在下的等宽按钮；文件操作与导出操作分组
// ============================================================
@Composable
private fun WordActionBar(
    onAi: () -> Unit,
    onOpen: () -> Unit,
    onStash: () -> Unit,
    onNewBlank: () -> Unit,
    onExportDocx: () -> Unit,
    onExportPdf: () -> Unit,
    onExportText: (String) -> Unit,
    onSendTo: (String) -> Unit,
    onImportExchange: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    Surface(
        tonalElevation = 3.dp, shadowElevation = UI_ELEVATION_MED, color = MaterialTheme.colorScheme.surface,
        shape = UI_CARD_RADIUS, modifier = Modifier.fillMaxWidth().padding(horizontal = UI_SPACE_CARD, vertical = 8.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val cell = Modifier.weight(1f)
            // 文件操作组：AI / 暂存 / 新建 / 打开
            WordBarCell(cell, Icons.Default.AutoAwesome, "AI", emphasized = true, onClick = onAi)
            WordBarCell(cell, Icons.Default.Bookmark, "暂存", emphasized = false, onClick = onStash)
            WordBarCell(cell, Icons.Default.NoteAdd, "新建", emphasized = false, onClick = onNewBlank)
            WordBarCell(cell, Icons.Default.FolderOpen, "打开", emphasized = false, onClick = onOpen)
            // 分组分隔线
            Box(
                Modifier.height(34.dp).width(1.dp)
                    .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            )
            // 导出操作组：Word / PDF / 更多
            WordBarCell(cell, Icons.Default.Description, "导出 Word", emphasized = true, onClick = onExportDocx)
            WordBarCell(cell, Icons.Default.PictureAsPdf, "转 PDF", emphasized = true, onClick = onExportPdf)
            Box(cell) {
                WordBarCell(Modifier.fillMaxWidth(), Icons.Default.FileDownload, "更多", emphasized = true) { menuOpen = true }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("导出 Markdown (.md)") }, onClick = { menuOpen = false; onExportText("md") })
                    DropdownMenuItem(text = { Text("导出 纯文本 (.txt)") }, onClick = { menuOpen = false; onExportText("txt") })
                    DropdownMenuItem(text = { Text("自定义后缀导出…") }, onClick = { menuOpen = false; onExportText("custom") })
                    DropdownMenuItem(text = { Text("发送到 PPTX") }, onClick = { menuOpen = false; onSendTo(MarkdownExchange.PPTX) })
                    DropdownMenuItem(text = { Text("发送到 公众号") }, onClick = { menuOpen = false; onSendTo(MarkdownExchange.WECHAT) })
                    DropdownMenuItem(text = { Text("从其他编辑器导入") }, onClick = { menuOpen = false; onImportExchange() })
                }
            }
        }
    }
}

/** 底部单个操作格：图标在上、文字在下，长文字不换行截断 */
@Composable
private fun WordBarCell(
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    emphasized: Boolean,
    onClick: () -> Unit
) {
    val contentColor = if (emphasized) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = modifier.clip(UI_BTN_RADIUS).clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 2.dp)
            .heightIn(min = 52.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(icon, contentDescription = label, tint = contentColor, modifier = Modifier.size(19.dp))
        Spacer(Modifier.height(3.dp))
        Text(
            label, fontSize = 10.sp, color = contentColor,
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

// ============================================================
// 预览子页：公文纸面渲染（点字即改）+ 检索 + 空态
// ============================================================
@Composable
private fun PaperPreview(
    doc: GovDoc?,
    busy: Boolean = false,
    searchOpen: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onToggleSearch: () -> Unit,
    onCloseDoc: () -> Unit,
    fidelityNotes: List<String>,
    onDismissFidelity: () -> Unit,
    onStartEdit: (EditTarget) -> Unit,
    onWebViewReady: (WebView) -> Unit,
    fitMode: PreviewFitMode,
    onToggleFitMode: () -> Unit,
    immersive: Boolean,
    onToggleImmersive: () -> Unit,
    detectedFieldsCount: Int,
    onOpenFields: () -> Unit
) {
    if (doc == null) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(36.dp), strokeWidth = 3.dp, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(16.dp))
                Text("正在生成公文…", fontWeight = FontWeight.Medium, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = CircleShape, modifier = Modifier.size(76.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Article, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(38.dp)) }
                }
                Spacer(Modifier.height(18.dp))
                Text("公文预览", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(Modifier.height(8.dp))
                Text("在「编辑」页写好 Markdown，\n切到「预览」即自动生成公文并在此排版、点字直接改；\n也可点底部「打开」载入 .md 或 .docx 文件。", fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        // 精简信息行（仅一行，最大化纸面）：
        // 标题 + 适应屏宽/原版A4切换 + 待填字段 + 全屏 + 检索 + 关闭
        if (!immersive) {
            Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp, shadowElevation = 1.dp, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(doc.title.ifBlank { "公文" }, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (detectedFieldsCount > 0) {
                            FilledTonalButton(
                                onClick = onOpenFields,
                                modifier = Modifier.height(28.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.width(3.dp))
                                Text("待填 $detectedFieldsCount", fontSize = 11.sp)
                            }
                            Spacer(Modifier.width(2.dp))
                        }
                        Surface(
                            onClick = onToggleFitMode,
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                            shape = UI_RADIUS_SM,
                            modifier = Modifier.height(28.dp)
                        ) {
                            Row(
                                Modifier.padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    if (fitMode == PreviewFitMode.FIT_WIDTH) Icons.Default.Article else Icons.Default.Print,
                                    contentDescription = "切换预览模式",
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(3.dp))
                                Text(
                                    if (fitMode == PreviewFitMode.FIT_WIDTH) "适应屏宽" else "原版A4",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                        IconButton(onClick = onToggleImmersive, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.Fullscreen, "全屏预览", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = onToggleSearch, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.Search, "检索正文", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = onCloseDoc, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.Close, "关闭文档", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (searchOpen) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onToggleSearch, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.ArrowBack, "退出检索", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp)) }
                            OutlinedTextField(value = query, onValueChange = onQueryChange, placeholder = { Text("搜索正文 / 表格…", fontSize = 14.sp) }, singleLine = true, modifier = Modifier.weight(1f), textStyle = TextStyle(fontSize = 14.sp),
                                trailingIcon = if (query.isNotEmpty()) { { IconButton(onClick = { onQueryChange("") }) { Icon(Icons.Default.Close, "清空检索词", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp)) } } } else null)
                        }
                    }
                }
            }
        }

        // 保真度提示
        if (fidelityNotes.isNotEmpty() && !immersive) {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Info, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("本文含 ${fidelityNotes.joinToString("、")}，已按原样保留、暂不可直接编辑", fontSize = 11.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismissFidelity, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, "关闭提示", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        // 纸面 / 检索结果（去掉四周留白，把宽度与高度全部让给文档）
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            val searching = searchOpen && query.isNotBlank()
            val hits = GovDocSearch.search(doc, query)
            if (searching) {
                if (hits.isNotEmpty()) {
                    Column(Modifier.fillMaxSize()) {
                        Text("找到 ${hits.size} 处匹配「$query」", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp))
                        LazyColumn(Modifier.fillMaxSize()) {
                            items(hits) { h ->
                                val label = if (h.row >= 0) "第 ${h.blockIndex + 1} 块 · 第 ${h.row + 1} 行 ${h.col + 1} 列" else "第 ${h.blockIndex + 1} 段"
                                Surface(
                                    onClick = { onStartEdit(EditTarget(h.blockIndex, h.row, h.col)); onToggleSearch() },
                                    color = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp, shadowElevation = 2.dp,
                                    shape = UI_RADIUS_MD, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                                ) {
                                    Column(Modifier.padding(12.dp)) {
                                        Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                                        Spacer(Modifier.height(4.dp))
                                        Text(h.preview, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurface)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("未找到「$query」", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
                // 纸面预览：适应屏宽 / 原版打印两种模式
                GovDocPaper(
                    doc = doc,
                    fitMode = fitMode,
                    onStartEdit = onStartEdit,
                    onWebViewReady = onWebViewReady
                )
            }
        }
    }
}

/**
 * 纸面预览：用 WebView 渲染 [DocxHtml.govDocToHtml] 生成的高保真 HTML。
 *
 * - 适应屏宽（默认）：真实字号 + 按屏宽流式重排，手机上清晰可读；
 * - 原版打印：真实纸张尺寸 + 等比缩放 + 模拟分页，还原 WPS / Word 打印版面。
 *
 * 点击段落 / 单元格经 JS 桥（editBridge.startEdit）触发就地编辑弹窗；编辑结果写回
 * [GovDoc] 后通过 [DocxHtml.applyEditsScript] 局部更新 DOM 文本，不重载页面、
 * 不丢滚动位置、保留全部 CSS 格式。渲染失败降级到 [SimpleTextFallback]。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun GovDocPaper(
    doc: GovDoc,
    fitMode: PreviewFitMode,
    onStartEdit: (EditTarget) -> Unit,
    onWebViewReady: (WebView) -> Unit
) {
    var loadProgress by remember { mutableStateOf(0) }
    var loadFailed by remember { mutableStateOf(false) }
    var wvRef by remember { mutableStateOf<WebView?>(null) }
    var latestDoc by remember { mutableStateOf(doc) }
    latestDoc = doc
    // Word 来源以 originalDocx 为骨架 key：编辑文字后 HTML 不变，只走下方 DOM 局部更新，
    // 避免整页重载造成滚动归零、闪烁与字号跳变；Markdown 来源随 doc 正常重算。
    val htmlKey = remember(doc) { doc.originalDocx ?: doc }
    val htmlResult = remember(htmlKey, fitMode) {
        runCatching { DocxHtml.govDocToHtml(doc, doc.originalDocx, fitMode) }
    }
    if (loadFailed || htmlResult.isFailure) {
        SimpleTextFallback(doc = doc, onStartEdit = onStartEdit)
        return
    }
    val html = htmlResult.getOrNull() ?: return
    // Word 来源：HTML 骨架不变，编辑只更新正文文本，避免整页重载导致缩放 / 滚动归零
    LaunchedEffect(doc) {
        runCatching {
            wvRef?.takeIf { it.tag as? String == html }
                ?.evaluateJavascript(DocxHtml.applyEditsScript(doc), null)
        }
    }
    DisposableEffect(Unit) {
        onDispose { wvRef = null }
    }
    Column(modifier = Modifier.fillMaxSize().background(Color(0xFFE8E8E8))) {
        if (loadProgress in 1..99) {
            LinearProgressIndicator(
                progress = { loadProgress / 100f },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = Color.Transparent
            )
        }
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.loadWithOverviewMode = true
                    settings.useWideViewPort = true
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.setSupportZoom(true)
                    settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            loadProgress = 100
                            runCatching {
                                view?.evaluateJavascript(DocxHtml.applyEditsScript(latestDoc), null)
                            }
                        }
                        override fun onReceivedError(view: WebView?, errorCode: Int, description: String?, failingUrl: String?) {
                            loadFailed = true
                        }
                    }
                    webChromeClient = object : android.webkit.WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            loadProgress = newProgress
                        }
                    }
                    isVerticalScrollBarEnabled = true
                    setBackgroundColor(0xFFE8E8E8.toInt())
                    addJavascriptInterface(object : Any() {
                        @JavascriptInterface
                        fun startEdit(block: Int, row: Int, col: Int) {
                            val t = if (row < 0) EditTarget(block, runIndex = -1) else EditTarget(block, row, col)
                            onStartEdit(t)
                        }
                    }, "editBridge")
                    wvRef = this
                    onWebViewReady(this)
                }
            },
            update = { wv ->
                if (html != wv.tag as? String) {
                    wv.tag = html
                    wv.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
                }
            },
            modifier = Modifier.fillMaxWidth().weight(1f)
        )
    }
}

/**
 * 安全释放 WebView：先将其从父视图摘除再 destroy，避免仍附着在视图层级时调用
 * destroy() 抛出的 IllegalStateException（"Cannot destroy WebView while still attached"）导致闪退。
 */
private fun safeDestroyWebView(wv: WebView?) {
    if (wv == null) return
    try { (wv.parent as? ViewGroup)?.removeView(wv) } catch (_: Throwable) {}
    try { wv.stopLoading() } catch (_: Throwable) {}
    try { wv.destroy() } catch (_: Throwable) {}
}

/**
 * 简化文本降级预览：WebView 渲染失败或 HTML 解析异常时使用。
 * 把每个段落 / 表格转成可读的纯文本（保留基础格式如粗斜下划线），
 * 用户仍可点段落进入就地编辑弹窗，导出功能不受影响。
 */
@Composable
private fun SimpleTextFallback(
    doc: GovDoc,
    onStartEdit: (EditTarget) -> Unit
) {
    Column(
        Modifier.fillMaxSize().background(Color(0xFFE8E8E8))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
            shape = UI_RADIUS_SM,
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
        ) {
            Text(
                "WebView 渲染失败，已切换到简化文本预览（可点段落编辑）",
                fontSize = 11.sp, lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(UI_SPACE_CARD)
            )
        }
        doc.blocks.forEachIndexed { idx, b ->
            when (b) {
                is Block.Para -> {
                    val fullText = b.runs.joinToString("") { it.text }
                    Surface(
                        onClick = { onStartEdit(EditTarget(idx, runIndex = -1)) },
                        color = Color.White, shape = UI_RADIUS_SM,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                    ) {
                        Text(
                            fullText.ifBlank { "（空段落）" },
                            fontSize = 14.sp, lineHeight = 22.sp,
                            modifier = Modifier.padding(UI_SPACE_CARD)
                        )
                    }
                }
                is Block.Table -> {
                    Surface(
                        color = Color.White, shape = UI_RADIUS_SM,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                    ) {
                        Column(Modifier.padding(8.dp)) {
                            Text("表格（${b.rows.size} 行）", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            b.rows.forEachIndexed { ri, row ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                    row.forEachIndexed { ci, cell ->
                                        val text = cell.joinToString("") { it.text }
                                        Surface(
                                            onClick = { onStartEdit(EditTarget(idx, ri, ci)) },
                                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                            shape = UI_RADIUS_SM,
                                            modifier = Modifier.weight(1f).padding(horizontal = 1.dp)
                                        ) {
                                            Text(
                                                text.ifBlank { "·" },
                                                fontSize = 12.sp,
                                                maxLines = 3, overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(6.dp)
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
}
