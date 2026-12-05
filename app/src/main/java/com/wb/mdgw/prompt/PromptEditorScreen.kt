package com.wb.mdgw.prompt

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wb.mdgw.BrandTokens
import com.wb.mdgw.MarkdownSnippets
import com.wb.mdgw.UndoHistoryStore
import kotlinx.coroutines.delay

/**
 * 提示词全屏编辑器：撤销/重做、查找/替换、字号、自动保存。
 * 状态由本页持有，自动保存回调 [onSave] 写回底层 Store。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PromptEditorScreen(
    initial: SavedPrompt,
    onSave: (String, String) -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var title by remember { mutableStateOf(initial.title) }
    var tfv by remember { mutableStateOf(TextFieldValue(initial.content, TextRange(initial.content.length))) }
    var fontSize by remember { mutableStateOf(14) }
    var undoStack by remember { mutableStateOf(emptyList<UndoHistoryStore.MdUndoSnapshot>()) }
    var redoStack by remember { mutableStateOf(emptyList<UndoHistoryStore.MdUndoSnapshot>()) }
    var saveState by remember { mutableStateOf("已保存") }
    var confirmDelete by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }

    // 查找/替换
    var showFind by remember { mutableStateOf(false) }
    var showReplace by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var matchIndex by remember { mutableStateOf(0) }
    val matches = remember(tfv.text, query) { PromptOps.findAll(tfv.text, query) }

    // 编辑 / 预览切换
    var preview by remember { mutableStateOf(false) }
    val previewLines = remember(tfv.text, preview) {
        if (preview) PromptMdRender.render(tfv.text) else emptyList()
    }

    // 自动保存：输入停顿 0.8s 后落盘
    LaunchedEffect(title, tfv.text) {
        saveState = "保存中…"
        delay(800)
        onSave(title, tfv.text)
        saveState = "已自动保存"
    }

    fun commitChange(next: TextFieldValue) {
        undoStack = (undoStack + UndoHistoryStore.MdUndoSnapshot.of(tfv)).takeLast(60)
        redoStack = emptyList()
        tfv = next
    }

    /** 插入 Markdown 格式片段（加粗/斜体/标题等），落光标到占位符内；预览态先切回编辑 */
    fun insertSnippet(s: MarkdownSnippets.Snippet) {
        if (preview) preview = false
        val r = MarkdownSnippets.apply(tfv.text, tfv.selection.min, tfv.selection.max, s)
        commitChange(tfv.copy(r.text, TextRange(r.caret)))
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        redoStack = (redoStack + UndoHistoryStore.MdUndoSnapshot.of(tfv)).takeLast(60)
        tfv = UndoHistoryStore.MdUndoSnapshot.toTfv(undoStack.last())
        undoStack = undoStack.dropLast(1)
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        undoStack = (undoStack + UndoHistoryStore.MdUndoSnapshot.of(tfv)).takeLast(60)
        tfv = UndoHistoryStore.MdUndoSnapshot.toTfv(redoStack.last())
        redoStack = redoStack.dropLast(1)
    }

    /** 跳到第 index 个匹配并选中 */
    fun gotoMatch(index: Int) {
        if (matches.isEmpty()) return
        val i = ((index % matches.size) + matches.size) % matches.size
        matchIndex = i
        val r = matches[i]
        tfv = tfv.copy(selection = TextRange(r.first, r.last + 1))
    }

    fun replaceCurrent() {
        if (matches.isEmpty()) return
        val r = matches[matchIndex.coerceIn(matches.indices)]
        val (next, cursor) = PromptOps.replaceRange(tfv.text, r, replacement)
        commitChange(tfv.copy(next, TextRange(cursor)))
    }

    fun replaceAllMatches() {
        if (query.isEmpty()) return
        val (next, count) = PromptOps.replaceAll(tfv.text, query, replacement)
        if (count > 0) {
            commitChange(tfv.copy(next, TextRange(next.length)))
            Toast.makeText(context, "已替换 $count 处", Toast.LENGTH_SHORT).show()
        }
    }

    Scaffold(
        containerColor = BrandTokens.BrandPaper,
        topBar = {
            TopAppBar(
                title = {
                    TextField(
                        value = title, onValueChange = { title = it },
                        placeholder = { Text("未命名提示词", fontSize = 14.sp) },
                        singleLine = true,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                            cursorColor = BrandTokens.BrandRed
                        ),
                        textStyle = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "更多")
                        }
                        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                            DropdownMenuItem(
                                text = { Text("删除这条提示词") },
                                onClick = { menuExpanded = false; confirmDelete = true },
                                leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) }
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BrandTokens.BrandPaper)
            )
        }
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 12.dp)) {
            // 工具条第一行：编辑/预览切换 + 撤销/重做 + 查找/替换 + 字号 + 保存提示
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 编辑 / 预览 切换
                Row(
                    Modifier.background(Color(0xFFF0E9E0), RoundedCornerShape(16.dp)),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = { preview = false },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                    ) {
                        Icon(Icons.Default.Edit, null, Modifier.size(14.dp),
                            tint = if (!preview) BrandTokens.BrandRed else Color(0xFF999999))
                        Spacer(Modifier.width(3.dp))
                        Text("编辑", fontSize = 12.sp, color = if (!preview) BrandTokens.BrandRed else Color(0xFF999999))
                    }
                    TextButton(
                        onClick = { preview = true },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                    ) {
                        Icon(Icons.Default.Visibility, null, Modifier.size(14.dp),
                            tint = if (preview) BrandTokens.BrandRed else Color(0xFF999999))
                        Spacer(Modifier.width(3.dp))
                        Text("预览", fontSize = 12.sp, color = if (preview) BrandTokens.BrandRed else Color(0xFF999999))
                    }
                }
                Spacer(Modifier.width(8.dp))
                ToolIcon(Icons.Default.Undo, "上一步", undoStack.isNotEmpty()) { undo() }
                ToolIcon(Icons.Default.Redo, "下一步", redoStack.isNotEmpty()) { redo() }
                ToolIcon(Icons.Default.Search, "查找") { if (preview) preview = false; showFind = true }
                TextButton(
                    onClick = {
                        if (preview) preview = false
                        showFind = true; showReplace = true
                    },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                ) { Text("替换", fontSize = 12.sp, color = BrandTokens.BrandRed) }
                Spacer(Modifier.weight(1f))
                Text(saveState, fontSize = 10.sp, color = Color(0xFF999999))
            }

            // 工具条第二行（仅编辑态）：Markdown 格式片段 + 字号，横向滚动
            if (!preview) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MarkdownSnippets.SNIPPETS.forEach { s ->
                        TextButton(
                            onClick = { insertSnippet(s) },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                        ) { Text(s.label, fontSize = 12.sp, color = BrandTokens.BrandRed) }
                    }
                    Spacer(Modifier.width(6.dp))
                    TextButton(onClick = { fontSize = (fontSize - 2).coerceIn(10, 30) }) { Text("A-", fontSize = 12.sp) }
                    TextButton(onClick = { fontSize = (fontSize + 2).coerceIn(10, 30) }) { Text("A+", fontSize = 12.sp) }
                }
            } else {
                // 预览态：保留查找/替换入口的等效提示
                Text("预览模式：显示富文本效果，复制仍为 Markdown 源文本", fontSize = 11.sp, color = Color(0xFF999999))
            }

            // 查找/替换条
            if (showFind) {
                Column(Modifier.fillMaxWidth().background(Color(0xFFF4F1EC)).padding(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = query, onValueChange = { query = it; matchIndex = 0 },
                            placeholder = { Text("查找", fontSize = 12.sp) },
                            singleLine = true, modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("${if (matches.isEmpty()) 0 else matchIndex + 1}/${matches.size}", fontSize = 11.sp)
                        IconButton(onClick = { gotoMatch(matchIndex - 1) }) {
                            Icon(Icons.Default.KeyboardArrowUp, contentDescription = "上一个", modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = { gotoMatch(matchIndex + 1) }) {
                            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "下一个", modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = { showFind = false }) {
                            Icon(Icons.Default.Close, contentDescription = "关闭查找", modifier = Modifier.size(18.dp), tint = Color(0xFF888888))
                        }
                    }
                    if (showReplace) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                            OutlinedTextField(
                                value = replacement, onValueChange = { replacement = it },
                                placeholder = { Text("替换为", fontSize = 12.sp) },
                                singleLine = true, modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(4.dp))
                            TextButton(onClick = { replaceCurrent() }) { Text("替换") }
                            TextButton(onClick = { replaceAllMatches() }) { Text("全部") }
                        }
                    }
                }
            }

            // 内容区：编辑态 = 纯文本输入（源文本）；预览态 = 富文本渲染
            if (preview) {
                Column(
                    Modifier.fillMaxSize().padding(top = 8.dp).verticalScroll(rememberScrollState())
                ) {
                    if (previewLines.isEmpty()) {
                        Text("（空白，切回编辑输入内容）", fontSize = 13.sp, color = Color(0xFF999999))
                    } else {
                        previewLines.forEach { line -> PreviewLine(line, fontSize) }
                    }
                }
            } else {
                TextField(
                    value = tfv, onValueChange = { commitChange(it) },
                    modifier = Modifier.fillMaxSize().padding(top = 8.dp),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = fontSize.sp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                        cursorColor = BrandTokens.BrandRed
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default)
                )
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除提示词") },
            text = { Text("确定删除「${title.ifBlank { "未命名" }}」吗？此操作不可撤销。") },
            confirmButton = {
                TextButton(onClick = onDelete) { Text("删除", color = BrandTokens.BrandRed) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun ToolIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(icon, contentDescription = label,
            tint = if (enabled) BrandTokens.BrandRed else Color(0xFFCCCCCC),
            modifier = Modifier.size(20.dp))
    }
}

/** 把一行富文本渲染结果转成 AnnotatedString 显示（字号随用户设定步进） */
@Composable
private fun PreviewLine(line: PromptMdRender.RenderLine, fontSize: Int) {
    val isHeading = line.kind in setOf(
        PromptMdRender.Kind.H1, PromptMdRender.Kind.H2, PromptMdRender.Kind.H3,
        PromptMdRender.Kind.H4, PromptMdRender.Kind.H5, PromptMdRender.Kind.H6
    )
    val annotated = buildAnnotatedString {
        line.spans.forEach { s ->
            val scale = when (line.kind) {
                PromptMdRender.Kind.H1 -> 1.4f
                PromptMdRender.Kind.H2 -> 1.25f
                PromptMdRender.Kind.H3 -> 1.12f
                else -> 1f
            }
            val size = (fontSize * scale).sp
            val style = SpanStyle(
                fontSize = size,
                fontWeight = if (s.bold || isHeading) FontWeight.Bold else FontWeight.Normal,
                fontStyle = if (s.italic) FontStyle.Italic else FontStyle.Normal,
                textDecoration = if (s.strike) TextDecoration.LineThrough else null,
                fontFamily = if (s.code || line.kind == PromptMdRender.Kind.CODE) FontFamily.Monospace else null,
                color = when {
                    line.kind == PromptMdRender.Kind.QUOTE -> BrandTokens.BrandRed
                    s.link != null -> Color(0xFF1565C0)
                    else -> BrandTokens.BrandInk
                }
            )
            withStyle(style) { append(s.text) }
        }
    }
    Text(
        text = annotated,
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = (line.indent * 16).dp,
                top = if (isHeading) 8.dp else 2.dp,
                bottom = if (isHeading) 2.dp else 2.dp
            )
            .background(
                if (line.kind == PromptMdRender.Kind.CODE) Color(0xFFF4F1EC) else Color.Transparent,
                RoundedCornerShape(4.dp)
            )
            .padding(if (line.kind == PromptMdRender.Kind.CODE) 6.dp else 0.dp),
        lineHeight = (fontSize * 1.45).sp
    )
}
