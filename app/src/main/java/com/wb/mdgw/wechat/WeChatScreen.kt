package com.wb.mdgw.wechat

import com.wb.mdgw.UI_ELEVATION_MED

import com.wb.mdgw.UI_TOUCH_TARGET

import com.wb.mdgw.UI_SPACE_CARD

import android.content.Context
import android.net.Uri
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Button
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.material3.SnackbarHostState
import com.wb.mdgw.AppSettings
import com.wb.mdgw.EditPreviewBar
import com.wb.mdgw.MarkdownExchange
import com.wb.mdgw.MarkdownExchangeDialog
import com.wb.mdgw.MarkdownSnippets
import com.wb.mdgw.MdEditorPane
import com.wb.mdgw.UI_CARD_RADIUS
import com.wb.mdgw.UI_BTN_RADIUS
import com.wb.mdgw.UI_ACTION_HEIGHT
import com.wb.mdgw.UndoHistoryStore
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * 陈律工具箱「公众号」Tab：Markdown → 微信公众号排版。
 *
 * 布局（去除原 MD2WeChat 的左右「分屏」，改为子 Tab 切换）：
 *   顶部控制栏  -> 主题下拉 + 编辑CSS + 恢复默认
 *   中部主体    -> 编辑 / 预览 两个子 Tab（无分屏）
 *   底部功能栏  -> 转换排版 / 一键复制 / 清空 / 导入MD
 *   弹窗        -> 自定义 CSS 编辑（见 CssEditDialog）
 *
 * 状态管理：使用 Composable remember（不引入 ViewModel 依赖）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeChatScreen(snackbar: SnackbarHostState, onBack: () -> Unit) {
    val context = LocalContext.current
    val converter = remember { MdWechatConverter(context.applicationContext) }

    // 草稿：进入时静默恢复上次的正文（主题/自定义 CSS 由全局共享设置承载）
    val draft = remember { WeChatDraftStore.load(context) }

    var mdTfv by remember { mutableStateOf(TextFieldValue(draft?.markdown ?: "")) }
    var showAi by remember { mutableStateOf(false) }
    // 字号（各 Tab 独立记忆）与撤销/重做栈（持久化版）
    var fontSize by remember { mutableStateOf(15) }
    val (initialMdUndo, initialMdRedo) = remember(context) {
        UndoHistoryStore.MdWechatUndoStore.load(context)
            ?: (emptyList<UndoHistoryStore.MdUndoSnapshot>() to emptyList())
    }
    var undoStack by remember { mutableStateOf(initialMdUndo) }
    var redoStack by remember { mutableStateOf(initialMdRedo) }
    LaunchedEffect(undoStack, redoStack) {
        withContext(Dispatchers.IO) {
            UndoHistoryStore.MdWechatUndoStore.save(context, undoStack, redoStack)
        }
    }
    // 跨编辑器（WORD / PPTX）互传的 Markdown
    var incomingMd by remember { mutableStateOf<MarkdownExchange.Payload?>(null) }
    // 主题与自定义 CSS：全局共享状态，「设置」Tab 与本页实时同步
    val themeKey by AppSettings.wechatTheme.collectAsState()
    val effectiveCss by AppSettings.wechatCss.collectAsState()
    var subView by remember { mutableStateOf(SubView.EDIT) }
    // 沉浸式布局：顶 / 底工具栏默认收起，仅常驻「编辑|预览」切换条
    var topExpanded by remember { mutableStateOf(false) }
    var bottomExpanded by remember { mutableStateOf(false) }
    var showCss by remember { mutableStateOf(false) }
    // 预览 WebView 引用：复制按钮依赖它执行「原生全选+复制」，与输入法复制同源
    var previewWebView by remember { mutableStateOf<WebView?>(null) }
    // WebView 是否已加载完成（onPageFinished 后才可执行原生复制，否则 DOM 不完整）
    var webViewLoaded by remember { mutableStateOf(false) }
    // 编辑态点「复制」时，先切到预览并等加载完成再复制
    var pendingCopy by remember { mutableStateOf(false) }
    // 编辑态点「导出 PDF」时，先切到预览并等加载完成再调系统打印
    var pendingPrint by remember { mutableStateOf(false) }

    // 预览用完整文档（<head><style>）；复制用纯内联片段（零 <head>/<style>/class）
    val previewHtml = remember(mdTfv.text, effectiveCss) {
        converter.convertForPreview(mdTfv.text, effectiveCss)
    }
    val copyHtml = remember(mdTfv.text, effectiveCss) {
        converter.convertForCopy(mdTfv.text, effectiveCss)
    }

    // 公众号草稿防抖自动保存：正文 / 主题 / 自定义 CSS 任一变化即落盘，下次进入静默恢复
    LaunchedEffect(mdTfv.text, themeKey, effectiveCss) {
        delay(500)
        WeChatDraftStore.save(
            context,
            WeChatDraftStore.WeChatDraft(
                markdown = mdTfv.text,
                themeKey = themeKey,
                customCss = effectiveCss
            )
        )
    }

    // ---------- 跨编辑器 Markdown 互传 ----------
    fun sendTo(target: String) {
        val overwritten = MarkdownExchange.send(context, MarkdownExchange.WECHAT, target, mdTfv.text)
        val msg = if (overwritten)
            "已发送（覆盖了之前发给${MarkdownExchange.sourceName(target)}的未导入内容），打开即可导入"
        else "已发送，打开${MarkdownExchange.sourceName(target)}即可导入"
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }
    fun openImportExchange() {
        val p = MarkdownExchange.peek(context, MarkdownExchange.WECHAT)
        if (p != null && p.text.isNotBlank()) incomingMd = p
        else Toast.makeText(context, "暂无可导入的内容", Toast.LENGTH_SHORT).show()
    }
    fun applyIncoming(append: Boolean) {
        val p = incomingMd ?: return
        val merged = if (append) {
            val base = mdTfv.text.trimEnd()
            if (base.isEmpty()) p.text else "$base\n\n${p.text}"
        } else p.text
        mdTfv = TextFieldValue(merged, TextRange(merged.length))
        undoStack = emptyList(); redoStack = emptyList()
        subView = SubView.EDIT
        MarkdownExchange.consume(context, MarkdownExchange.WECHAT)
        incomingMd = null
    }
    LaunchedEffect(Unit) {
        delay(600)
        MarkdownExchange.pendingFor(context, MarkdownExchange.WECHAT)?.let { incomingMd = it }
    }

    val pickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        val text = readTextFromUri(context, uri)
        if (text != null) {
            mdTfv = TextFieldValue(text)
            Toast.makeText(context, "已导入文件", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "导入失败：无法读取文件", Toast.LENGTH_SHORT).show()
        }
    }

    // 编辑态点「复制」后切到预览，等 WebView 加载完成再执行原生复制（与输入法同源）
    LaunchedEffect(subView, webViewLoaded, pendingCopy) {
        if (pendingCopy && subView == SubView.PREVIEW && webViewLoaded && previewWebView != null) {
            pendingCopy = false
            copyViaWebView(previewWebView, copyHtml, context)
        }
    }

    // 导出 PDF：预览态直接调系统打印；编辑态先切预览，加载完成后再打印
    fun requestPrintPdf() {
        if (subView == SubView.PREVIEW && webViewLoaded && previewWebView != null) {
            printWebViewToPdf(previewWebView, "公众号排版", context)
        } else {
            pendingPrint = true
            subView = SubView.PREVIEW
        }
    }
    LaunchedEffect(subView, webViewLoaded, pendingPrint) {
        if (pendingPrint && subView == SubView.PREVIEW && webViewLoaded && previewWebView != null) {
            pendingPrint = false
            printWebViewToPdf(previewWebView, "公众号排版", context)
        }
    }

    Scaffold(
        topBar = {
            // 主题工具栏：可折叠，默认收起（点切换条 ⌄ 展开）
            AnimatedVisibility(
                visible = topExpanded,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                Column {
                    ThemeToolbar(
                        themeKey = themeKey,
                        customized = ThemeStorage.hasCustom(context, themeKey),
                        onSelectTheme = { AppSettings.setWechatTheme(context, it) },
                        onEditCss = { showCss = true },
                        onReset = {
                            AppSettings.resetWechatCss(context)
                            Toast.makeText(context, "已恢复当前主题默认样式", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
            }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAi = true },
                containerColor = androidx.compose.ui.graphics.Color(0xFFB03A2E),
                contentColor = androidx.compose.ui.graphics.Color.White
            ) { Icon(androidx.compose.material.icons.Icons.Default.Edit, contentDescription = "AI 改写") }
        },
        bottomBar = {
            // 底部操作栏：可折叠，默认收起（点切换条 ⌃ 展开）
            AnimatedVisibility(
                visible = bottomExpanded,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                ActionBar(
                    onCopy = {
                        // 预览态且已加载完成：直接走 WebView 原生「全选+复制」，与输入法复制同源；
                        // 编辑态（WebView 未挂载）：先切到预览，等加载完成后再复制。
                        if (subView == SubView.PREVIEW && webViewLoaded && previewWebView != null) {
                            copyViaWebView(previewWebView, copyHtml, context)
                        } else {
                            pendingCopy = true
                            subView = SubView.PREVIEW
                        }
                    },
                    onClear = {
                        mdTfv = TextFieldValue(""); undoStack = emptyList(); redoStack = emptyList()
                    },
                    onExample = {
                        mdTfv = TextFieldValue(DEFAULT_MD); undoStack = emptyList(); redoStack = emptyList()
                    },
                    onImport = { pickLauncher.launch("text/*") },
                    onExportPdf = { requestPrintPdf() },
                    onSendTo = { sendTo(it) },
                    onImportExchange = { openImportExchange() }
                )
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // 常驻切换条：折叠顶栏开关 + 编辑/预览 + 折叠底栏开关（唯一常驻控件）
            EditPreviewBar(
                selectedIndex = subView.ordinal,
                onSelect = { subView = SubView.values()[it] },
                topExpanded = topExpanded,
                onToggleTop = { topExpanded = !topExpanded },
                bottomExpanded = bottomExpanded,
                onToggleBottom = { bottomExpanded = !bottomExpanded },
                onHome = onBack,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
            )
            Box(Modifier.fillMaxSize().weight(1f).padding(horizontal = 8.dp)) {
                // 编辑与预览互斥显示：编辑态不挂载 WebView，避免 WebView surface 浮到上层
                // 导致编辑框与预览叠在一起。复制时（见 LaunchedEffect）会先切到预览态。
                when (subView) {
                    SubView.EDIT -> MdEditorPane(
                        tfv = mdTfv,
                        fontSize = fontSize,
                        onFontSizeChange = { fontSize = it },
                        onChange = { newTfv ->
                            if (newTfv.text != mdTfv.text) {
                                undoStack = (undoStack + UndoHistoryStore.MdUndoSnapshot.of(mdTfv)).takeLast(60)
                                redoStack = emptyList()
                            }
                            mdTfv = newTfv
                        },
                        onInsert = { s ->
                            val r = MarkdownSnippets.apply(mdTfv.text, mdTfv.selection.start, mdTfv.selection.end, s)
                            mdTfv = TextFieldValue(r.text, TextRange(r.caret))
                        },
                        onUndo = {
                            if (undoStack.isNotEmpty()) {
                                redoStack = (redoStack + UndoHistoryStore.MdUndoSnapshot.of(mdTfv)).takeLast(60)
                                val snap = undoStack.last()
                                undoStack = undoStack.dropLast(1)
                                mdTfv = UndoHistoryStore.MdUndoSnapshot.toTfv(snap)
                            }
                        },
                        canUndo = undoStack.isNotEmpty(),
                        onRedo = {
                            if (redoStack.isNotEmpty()) {
                                undoStack = (undoStack + UndoHistoryStore.MdUndoSnapshot.of(mdTfv)).takeLast(60)
                                val snap = redoStack.last()
                                redoStack = redoStack.dropLast(1)
                                mdTfv = UndoHistoryStore.MdUndoSnapshot.toTfv(snap)
                            }
                        },
                        canRedo = redoStack.isNotEmpty(),
                        onClear = {
                            mdTfv = TextFieldValue(""); undoStack = emptyList(); redoStack = emptyList()
                        },
                        title = "公众号排版",
                        hint = "预览 / 复制将实时排版",
                        toolbarExpanded = topExpanded
                    )
                    SubView.PREVIEW -> PreviewPane(
                        previewHtml,
                        onWebViewReady = { previewWebView = it },
                        onLoaded = { webViewLoaded = it },
                        // 与编辑区（MdEditorPane 内部 4dp 内边距）对齐，保持同宽最大化
                        modifier = Modifier.fillMaxSize().padding(4.dp)
                    )
                }
            }
        }
    }

    if (showCss) {
        CssEditDialog(
            initialCss = effectiveCss,
            onDismiss = { showCss = false },
            onSave = {
                AppSettings.setWechatCss(context, it)
                showCss = false
            }
        )
    }

    // ---------- AI 改写 ----------
    if (showAi) {
        com.wb.mdgw.ai.AiInvokeSheet(
            title = com.wb.mdgw.ai.AiModulePresets.WECHAT.title,
            contextText = mdTfv.text,
            systemPrompt = com.wb.mdgw.ai.AiModulePresets.WECHAT.systemPrompt,
            quickPrompts = com.wb.mdgw.ai.AiModulePresets.WECHAT.quickPrompts,
            onApply = { text -> mdTfv = TextFieldValue(text) },
            onDismiss = { showAi = false }
        )
    }

    // ---------- 跨编辑器导入 Markdown ----------
    incomingMd?.let { p ->
        MarkdownExchangeDialog(
            sourceName = MarkdownExchange.sourceName(p.source),
            onReplace = { applyIncoming(false) },
            onAppend = { applyIncoming(true) },
            onDismiss = { MarkdownExchange.consume(context, MarkdownExchange.WECHAT); incomingMd = null }
        )
    }
}

private enum class SubView { EDIT, PREVIEW }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThemeToolbar(
    themeKey: String,
    customized: Boolean,
    onSelectTheme: (String) -> Unit,
    onEditCss: () -> Unit,
    onReset: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val currentName = ThemePreset.getThemeName(themeKey)

    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 主题紧凑下拉：替代原带 label 的高 TextField，省出编辑区高度
        Box(Modifier.weight(1f)) {
            Surface(
                onClick = { expanded = true },
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                shape = UI_BTN_RADIUS,
                modifier = Modifier.height(36.dp).fillMaxWidth()
            ) {
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        currentName,
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        Icons.Default.ArrowDropDown,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false }
            ) {
                ThemePreset.THEMES.forEach { theme ->
                    DropdownMenuItem(
                        text = { Text(theme.name) },
                        onClick = {
                            onSelectTheme(theme.key)
                            expanded = false
                        }
                    )
                }
            }
        }
        IconButton(
            onClick = onEditCss,
            modifier = Modifier.size(UI_TOUCH_TARGET)
        ) {
            Icon(
                Icons.Default.Edit,
                contentDescription = "编辑CSS",
                tint = MaterialTheme.colorScheme.primary
            )
        }
        IconButton(
            onClick = onReset,
            enabled = customized,
            modifier = Modifier.size(UI_TOUCH_TARGET)
        ) {
            Icon(
                Icons.Default.RestartAlt,
                contentDescription = "恢复默认",
                tint = if (customized) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outline
            )
        }
    }
}

@Composable
private fun ActionBar(
    onCopy: () -> Unit,
    onClear: () -> Unit,
    onExample: () -> Unit,
    onImport: () -> Unit,
    onExportPdf: () -> Unit,
    onSendTo: (String) -> Unit,
    onImportExchange: () -> Unit
) {
    Surface(
        tonalElevation = 3.dp, shadowElevation = UI_ELEVATION_MED, color = MaterialTheme.colorScheme.surface,
        shape = UI_CARD_RADIUS, modifier = Modifier.fillMaxWidth().padding(horizontal = UI_SPACE_CARD, vertical = 8.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(UI_SPACE_CARD)) {
            val btnMod = Modifier.weight(1f).height(UI_ACTION_HEIGHT)
            val btnPad = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
            Button(onClick = onCopy, shape = UI_BTN_RADIUS, modifier = btnMod, contentPadding = btnPad) {
                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(5.dp))
                Text("复制", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
            }
            OutlinedButton(
                onClick = onClear, shape = UI_BTN_RADIUS, modifier = btnMod,
                border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.outline),
                contentPadding = btnPad
            ) {
                Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(5.dp))
                Text("清空", fontSize = 14.sp, maxLines = 1, softWrap = false)
            }
            // 低频操作（载入示例 / 导入 MD）收进「更多」菜单，主操作更聚焦
            Box(modifier = btnMod) {
                var expanded by remember { mutableStateOf(false) }
                OutlinedButton(
                    onClick = { expanded = true }, shape = UI_BTN_RADIUS,
                    border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxSize(), contentPadding = btnPad
                ) {
                    Icon(Icons.Default.MoreHoriz, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("更多", fontSize = 14.sp, maxLines = 1, softWrap = false)
                }
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("导出 PDF（打印）") },
                        leadingIcon = { Icon(Icons.Default.PictureAsPdf, null, Modifier.size(18.dp)) },
                        onClick = { expanded = false; onExportPdf() }
                    )
                    DropdownMenuItem(
                        text = { Text("载入示例") },
                        onClick = { expanded = false; onExample() }
                    )
                    DropdownMenuItem(
                        text = { Text("导入 MD 文件") },
                        onClick = { expanded = false; onImport() }
                    )
                    DropdownMenuItem(
                        text = { Text("发送到 WORD") },
                        onClick = { expanded = false; onSendTo(MarkdownExchange.WORD) }
                    )
                    DropdownMenuItem(
                        text = { Text("发送到 PPTX") },
                        onClick = { expanded = false; onSendTo(MarkdownExchange.PPTX) }
                    )
                    DropdownMenuItem(
                        text = { Text("从其他编辑器导入") },
                        onClick = { expanded = false; onImportExchange() }
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewPane(
    html: String,
    onWebViewReady: (WebView?) -> Unit,
    onLoaded: (Boolean) -> Unit,
    modifier: Modifier = Modifier.fillMaxSize()
) {
    if (html.isBlank()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                "预览区域（输入内容后实时渲染）",
                color = MaterialTheme.colorScheme.outline
            )
        }
        return
    }
    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                // 启用 JS：复制按钮需执行 document.execCommand('copy') 触发原生富文本复制，
                // 与输入法全选-复制完全同源。预览 HTML 已在 MdWechatConverter 中剥离 script/iframe 等危险标签。
                settings.javaScriptEnabled = true
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.defaultTextEncodingName = "UTF-8"
                settings.loadWithOverviewMode = false
                settings.useWideViewPort = false
                settings.builtInZoomControls = false
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        // DOM 渲染完成后再视为就绪，复制才完整
                        onWebViewReady(this@apply)
                        onLoaded(true)
                    }
                }
            }
        },
        update = { webView ->
            // 重新加载前先标记未就绪，避免拿到半渲染的 DOM 进行复制
            onLoaded(false)
            webView.loadDataWithBaseURL(
                null,
                html,
                "text/html",
                "UTF-8",
                null
            )
        },
        onRelease = {
            onWebViewReady(null)
            onLoaded(false)
        },
        modifier = modifier
    )
}

/**
 * 通过预览 WebView 调用系统打印框架，把排版稿导出为 PDF（用户在系统打印界面选「另存为 PDF」）。
 * 走系统原生渲染，保真度最高；必须在 WebView 加载完成后调用。
 */
private fun printWebViewToPdf(webView: WebView?, jobName: String, context: Context) {
    if (webView == null) {
        Toast.makeText(context, "预览尚未加载完成，请稍后再试", Toast.LENGTH_SHORT).show()
        return
    }
    val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
    if (printManager == null) {
        Toast.makeText(context, "当前设备不支持打印 / 导出 PDF", Toast.LENGTH_SHORT).show()
        return
    }
    runCatching {
        val adapter = webView.createPrintDocumentAdapter(jobName)
        val attrs = PrintAttributes.Builder()
            .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
            .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
            .build()
        printManager.print(jobName, adapter, attrs)
    }.onFailure {
        Toast.makeText(context, "导出 PDF 失败：${it.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
    }
}

/**
 * 通过预览 WebView 执行「原生全选 + 复制」，产出与输入法复制完全一致的富文本 HTML。
 * 仅在 WebView 不可用或原生复制失败时，回退到 convertForCopy 的纯内联片段。
 */
private fun copyViaWebView(webView: WebView?, fallbackHtml: String, context: Context) {
    val wv = webView
    if (wv == null) {
        CopyUtils.copyRichText(context, fallbackHtml)
        Toast.makeText(context, "公众号排版已复制，直接粘贴公众号助手", Toast.LENGTH_LONG).show()
        return
    }
    wv.requestFocus()
    val js = """
        (function(){
          try {
            var sel = window.getSelection();
            sel.removeAllRanges();
            var range = document.createRange();
            range.selectNodeContents(document.body);
            sel.addRange(range);
            var ok = document.execCommand('copy');
            sel.removeAllRanges();
            return ok ? 'true' : 'false';
          } catch(e) { return 'false'; }
        })();
    """.trimIndent()
    wv.evaluateJavascript(js) { result ->
        if (result != "true") {
            // 原生复制失败（如 WebView 失焦被拦截），回退到自包含内联片段
            CopyUtils.copyRichText(context, fallbackHtml)
        }
        Toast.makeText(
            context,
            "公众号排版已复制，直接粘贴公众号助手",
            Toast.LENGTH_LONG
        ).show()
    }
}

/** 从 Uri 读取 .md 文本 */
private fun readTextFromUri(context: Context, uri: Uri): String? {
    return try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8)).readText()
        }
    } catch (e: Exception) {
        e.printStackTrace()
        null
    }
}

/** 初始示例：法律普法风格，覆盖标题/引用/列表/表格/代码块，便于直观预览 */
private val DEFAULT_MD = """
    # 民法典普法小课堂

    **法律深蓝普法主题**示例：把 Markdown 一键排成公众号精美图文，粘贴零错乱。

    ## 一、今日要点

    根据《民法典》相关规定，以下情形需要特别注意：

    - 合同签订应当采用**书面形式**
    - 格式条款需尽到提示说明义务
    - 诉讼时效一般为 *三年*

    > 法律提示：遇到纠纷建议第一时间保留证据，并及时咨询专业律师。

    ## 二、常见情形对比

    | 情形 | 处理方式 | 法律后果 |
    | --- | --- | --- |
    | 口头约定 | 举证困难 | 可能不被支持 |
    | 书面合同 | 清晰可查 | 优先保护 |
    | 公证文书 | 效力最强 | 直接采信 |

    ## 三、相关法条（示例）

    ```text
    第五百零九条 当事人应当按照约定全面履行自己的义务。
    ```

    更多内容可访问 [示例官网](https://example.com) 了解。

    ---

    *本文为普法示例，不构成正式法律意见。*
""".trimIndent()
