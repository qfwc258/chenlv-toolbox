@file:OptIn(ExperimentalMaterial3Api::class)

package com.wb.mdgw

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.compose.material3.SnackbarHostState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 我的文档：统一浏览「下载 / 陈律文档」下的全部产物（WORD / PPTX / PDF / 截图排版 / 生成文书）。
 * 支持打开、分享、删除；PDF 可一键带入「PDF 处理」加页码 / 盖章。
 */
data class DocItem(
    val uri: Uri,
    val name: String,
    val mime: String,
    val size: Long,
    val modified: Long,
    val relPath: String,
    /** 自定义输出目录下的真实文件路径；为此类文件删除时直接删 File，而非 MediaStore */
    val filePath: String? = null
) {
    val isPdf: Boolean get() = name.lowercase().endsWith(".pdf")
}

/**
 * 扫描全部产物：设置了自定义输出目录时递归扫描该目录；
 * 否则默认扫描「下载 / 陈律文档」（Q+ 走 MediaStore，低版本走 File）。
 */
fun scanDocuments(context: Context): List<DocItem> {
    val customRoot = FileUtils.customOutputDir(context)
    if (customRoot != null) return scanCustomDir(context, customRoot)
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) scanViaMediaStore(context)
    else scanViaFile(context)
}

/** 自定义输出目录扫描（含案件子目录），取最近修改的最多 1000 个文件，避免目录过大时卡顿。 */
private fun scanCustomDir(context: Context, rootPath: String): List<DocItem> = runCatching {
    val root = File(rootPath)
    if (!root.exists() || !root.isDirectory) return emptyList()
    val authority = "${context.packageName}.fileprovider"
    val displayRoot = rootPath.replaceFirst("/storage/emulated/0", "/sdcard").trimEnd('/')
    root.walkTopDown()
        .filter { it.isFile }
        .sortedByDescending { it.lastModified() }
        .take(1000)
        .mapNotNull { f ->
            runCatching {
                val rel = f.parentFile?.relativeTo(root)?.path
                    ?.takeIf { it != "." }?.replace(File.separatorChar, '/')
                DocItem(
                    uri = FileProvider.getUriForFile(context, authority, f),
                    name = f.name,
                    mime = mimeOf(f.name, null),
                    size = f.length(),
                    modified = f.lastModified(),
                    relPath = if (rel.isNullOrEmpty()) "$displayRoot/" else "$displayRoot/$rel/",
                    filePath = f.absolutePath
                )
            }.getOrNull()
        }
        .toList()
}.getOrDefault(emptyList())

/** 删除一个文档项：自定义目录直接删 File，默认目录删 MediaStore 项。 */
private fun deleteDocItem(context: Context, item: DocItem): Boolean {
    if (item.filePath != null) {
        return runCatching { File(item.filePath).delete() }.getOrDefault(false)
    }
    return runCatching { context.contentResolver.delete(item.uri, null, null) > 0 }
        .getOrDefault(false)
}

private fun mimeOf(name: String, reported: String?): String = when {
    !reported.isNullOrBlank() && reported != "application/octet-stream" && reported != "content/unknown" -> reported
    name.lowercase().endsWith(".pdf") -> FileUtils.PDF_MIME
    name.lowercase().endsWith(".docx") -> FileUtils.DOCX_MIME
    name.lowercase().endsWith(".doc") -> "application/msword"
    name.lowercase().endsWith(".pptx") ->
        "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    name.lowercase().endsWith(".ppt") -> "application/vnd.ms-powerpoint"
    name.lowercase().endsWith(".zip") -> "application/zip"
    name.lowercase().endsWith(".md") -> "text/markdown"
    name.lowercase().endsWith(".txt") -> "text/plain"
    else -> "*/*"
}

private fun scanViaMediaStore(context: Context): List<DocItem> {
    val out = mutableListOf<DocItem>()
    val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
    val projection = arrayOf(
        MediaStore.MediaColumns._ID,
        MediaStore.MediaColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.MIME_TYPE,
        MediaStore.MediaColumns.SIZE,
        MediaStore.MediaColumns.DATE_MODIFIED,
        MediaStore.MediaColumns.RELATIVE_PATH
    )
    runCatching {
        context.contentResolver.query(
            collection,
            projection,
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
            arrayOf("%陈律文档%"),
            "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
        )?.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val mimeCol = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
            val sizeCol = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
            val dateCol = c.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
            val relCol = c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
            while (c.moveToNext()) {
                val id = c.getLong(idCol)
                val name = c.getString(nameCol) ?: continue
                val uri = Uri.withAppendedPath(collection, id.toString())
                out.add(
                    DocItem(
                        uri = uri,
                        name = name,
                        mime = mimeOf(name, if (mimeCol >= 0) c.getString(mimeCol) else null),
                        size = if (sizeCol >= 0) c.getLong(sizeCol) else 0L,
                        modified = if (dateCol >= 0) c.getLong(dateCol) * 1000L else 0L,
                        relPath = if (relCol >= 0) c.getString(relCol) ?: "" else ""
                    )
                )
            }
        }
    }
    return out
}

private fun scanViaFile(context: Context): List<DocItem> = runCatching {
    val root = File(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
        "陈律文档"
    )
    if (!root.exists()) return emptyList()
    val authority = "${context.packageName}.fileprovider"
    root.walkTopDown()
        .filter { it.isFile }
        .mapNotNull { f ->
            // 个别文件无法被 FileProvider 共享时跳过，避免整页扫描失败
            runCatching {
                DocItem(
                    uri = FileProvider.getUriForFile(context, authority, f),
                    name = f.name,
                    mime = mimeOf(f.name, null),
                    size = f.length(),
                    modified = f.lastModified(),
                    relPath = "Download/陈律文档/" + (f.parentFile?.relativeTo(root)?.path?.takeIf { it != "." }?.let { "$it/" } ?: "")
                )
            }.getOrNull()
        }
        .sortedByDescending { it.modified }
        .toList()
}.getOrDefault(emptyList())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentsScreen(
    onBack: () -> Unit,
    snackbar: SnackbarHostState,
    onOpenPdf: (Uri) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<DocItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var confirmDelete by remember { mutableStateOf<DocItem?>(null) }
    var menuFor by remember { mutableStateOf<DocItem?>(null) }
    // 搜索 / 排序 / 多选批量操作
    var query by remember { mutableStateOf("") }
    var sortMode by remember { mutableStateOf(0) } // 0=最近修改 1=名称 2=大小
    var sortMenuOpen by remember { mutableStateOf(false) }
    val sortLabels = listOf("最近修改", "名称 A→Z", "大小从大到小")
    var selectionMode by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmBatchDelete by remember { mutableStateOf(false) }

    // 过滤 + 排序后的列表
    val visibleItems = remember(items, query, sortMode) {
        val filtered = if (query.isBlank()) items
        else items.filter { it.name.contains(query.trim(), ignoreCase = true) || it.relPath.contains(query.trim(), ignoreCase = true) }
        when (sortMode) {
            1 -> filtered.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            2 -> filtered.sortedByDescending { it.size }
            else -> filtered.sortedByDescending { it.modified }
        }
    }

    fun reload() {
        scope.launch {
            loading = true
            val list = withContext(Dispatchers.IO) { scanDocuments(context) }
            items = list
            loading = false
        }
    }

    LaunchedEffect(Unit) { reload() }

    fun performDelete(item: DocItem) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) { deleteDocItem(context, item) }
            if (ok) {
                snackbar.showSnackbar("已删除：${item.name}")
                reload()
            } else {
                snackbar.showSnackbar("删除失败：该文件可能由其他应用创建，请在系统文件管理器中删除")
            }
        }
    }

    fun performBatchDelete() {
        val targets = items.filter { it.uri.toString() in selected }
        scope.launch {
            val deleted = withContext(Dispatchers.IO) {
                targets.count { item -> deleteDocItem(context, item) }
            }
            selected = emptySet()
            selectionMode = false
            snackbar.showSnackbar("已删除 $deleted / ${targets.size} 个文件")
            reload()
        }
    }

    fun shareSelected() {
        val uris = items.filter { it.uri.toString() in selected }
        if (uris.isEmpty()) return
        runCatching {
            context.startActivity(FileUtils.shareMultipleIntent(uris.map { it.uri }, "*/*"))
        }.onFailure {
            scope.launch { snackbar.showSnackbar("无法分享：${it.message ?: ""}") }
        }
    }

    fun toggleSelected(uri: String) {
        selected = if (uri in selected) selected - uri else selected + uri
    }

    fun openItem(item: DocItem) {
        runCatching {
            context.startActivity(FileUtils.openIntent(item.uri, item.mime))
        }.onFailure {
            scope.launch { snackbar.showSnackbar("无法打开：${it.message ?: "没有可用应用"}") }
        }
    }

    fun shareItem(item: DocItem) {
        runCatching {
            context.startActivity(FileUtils.shareIntent(item.uri, item.name, item.mime))
        }.onFailure {
            scope.launch { snackbar.showSnackbar("无法分享：${it.message ?: ""}") }
        }
    }

    Scaffold(
        containerColor = com.wb.mdgw.BrandTokens.BrandPaper,
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        if (selectionMode) {
                            Text("已选 ${selected.size} 项", style = com.wb.mdgw.BrandTokens.BrandTopBarTitleStyle.copy(fontSize = com.wb.mdgw.BrandTokens.TYPE_TITLE_SP.sp))
                        } else {
                            Text(
                                "我的文档",
                                style = com.wb.mdgw.BrandTokens.BrandTopBarTitleStyle.copy(fontSize = com.wb.mdgw.BrandTokens.TYPE_TITLE_SP.sp)
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            if (selectionMode) { selectionMode = false; selected = emptySet() } else onBack()
                        }) {
                            Icon(
                                if (selectionMode) Icons.Default.Close else Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = if (selectionMode) "退出多选" else "返回"
                            )
                        }
                    },
                    actions = {
                        if (selectionMode) {
                            IconButton(onClick = { selected = if (selected.size == visibleItems.size) emptySet() else visibleItems.map { it.uri.toString() }.toSet() }) {
                                Icon(Icons.Default.Check, contentDescription = "全选/取消")
                            }
                            IconButton(onClick = { shareSelected() }) {
                                Icon(Icons.Default.Share, contentDescription = "分享所选")
                            }
                            IconButton(onClick = { confirmBatchDelete = true }) {
                                Icon(Icons.Default.Delete, contentDescription = "删除所选")
                            }
                        } else {
                            Box {
                                IconButton(onClick = { sortMenuOpen = true }) {
                                    Icon(Icons.Default.Sort, contentDescription = "排序")
                                }
                                DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                                    sortLabels.forEachIndexed { idx, label ->
                                        DropdownMenuItem(
                                            text = { Text(label) },
                                            leadingIcon = {
                                                if (sortMode == idx) Icon(Icons.Default.Check, contentDescription = null)
                                            },
                                            onClick = { sortMode = idx; sortMenuOpen = false }
                                        )
                                    }
                                }
                            }
                            IconButton(onClick = { reload() }) {
                                Icon(Icons.Default.Refresh, contentDescription = "刷新")
                            }
                        }
                    },
                    colors = com.wb.mdgw.BrandTokens.BrandTopAppBarColors
                )
                if (!selectionMode) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("搜索文件名 / 目录…", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        trailingIcon = {
                            if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "清空搜索")
                            }
                        },
                        singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }
                HorizontalDivider(
                    color = com.wb.mdgw.BrandTokens.BrandBronze.copy(alpha = 0.35f),
                    thickness = 1.dp
                )
            }
        }
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            when {
                loading -> {
                    CircularProgressIndicator(
                        Modifier.size(40.dp).align(Alignment.Center), strokeWidth = 3.dp
                    )
                }
                items.isEmpty() -> {
                    Column(
                        Modifier.align(Alignment.Center).padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Default.Folder,
                            null,
                            Modifier.size(56.dp),
                            tint = MaterialTheme.colorScheme.outline
                        )
                        Spacer(Modifier.height(12.dp))
                        Text("暂无文档", fontWeight = FontWeight.Medium, fontSize = 16.sp)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "当前位置：${FileUtils.outputLocationText(context)}\n生成文书、截图排版、WORD / PPTX 等产物都会保存在这里",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 18.sp
                        )
                    }
                }
                items.isNotEmpty() && visibleItems.isEmpty() -> {
                    Column(
                        Modifier.align(Alignment.Center).padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(Icons.Default.Search, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.outline)
                        Spacer(Modifier.height(12.dp))
                        Text("没有匹配的文档", fontWeight = FontWeight.Medium, fontSize = 16.sp)
                        Spacer(Modifier.height(4.dp))
                        TextButton(onClick = { query = "" }) { Text("清空搜索") }
                    }
                }
                else -> {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = 12.dp, vertical = 8.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(visibleItems, key = { it.uri.toString() }) { item ->
                            DocRow(
                                item = item,
                                selectionMode = selectionMode,
                                selected = item.uri.toString() in selected,
                                onSelectToggle = { toggleSelected(item.uri.toString()) },
                                onOpen = { openItem(item) },
                                onShare = { shareItem(item) },
                                onDelete = { confirmDelete = item },
                                onPdfProcess = { onOpenPdf(item.uri) },
                                menuExpanded = menuFor?.uri == item.uri,
                                onMenuToggle = { open ->
                                    menuFor = if (open) item else null
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    confirmDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("删除文件") },
            text = { Text("确定删除「${item.name}」吗？此操作不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    performDelete(item)
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text("取消") }
            }
        )
    }

    if (confirmBatchDelete) {
        AlertDialog(
            onDismissRequest = { confirmBatchDelete = false },
            title = { Text("批量删除") },
            text = { Text("确定删除选中的 ${selected.size} 个文件吗？此操作不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmBatchDelete = false
                    performBatchDelete()
                }) { Text("删除 ${selected.size} 项", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmBatchDelete = false }) { Text("取消") }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DocRow(
    item: DocItem,
    selectionMode: Boolean,
    selected: Boolean,
    onSelectToggle: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onPdfProcess: () -> Unit,
    menuExpanded: Boolean,
    onMenuToggle: (Boolean) -> Unit
) {
    // 与主页卡片同语言：宣纸色 + 1dp 金色左线 + 朱砂红圆形图标底 + Serif Semibold 标题
    Card(
        shape = UI_RADIUS_SM,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
            else com.wb.mdgw.BrandTokens.BrandParchment
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp, pressedElevation = 1.dp),
        modifier = Modifier.fillMaxWidth().combinedClickable(
            onClick = { if (selectionMode) onSelectToggle() else onOpen() },
            onLongClick = { if (!selectionMode) onSelectToggle() }
        )
    ) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 左侧 1dp 金色细线（与主页卡片同语言），高度与图标底对齐 40dp
            Box(
                Modifier
                    .width(1.dp)
                    .height(40.dp)
                    .background(com.wb.mdgw.BrandTokens.BrandBronze.copy(alpha = 0.6f))
            )
            Spacer(Modifier.width(12.dp))
            if (selectionMode) {
                Checkbox(checked = selected, onCheckedChange = { onSelectToggle() })
                Spacer(Modifier.width(4.dp))
            }
            // 图标：朱砂红 12% 透明圆形底 + 主色图标
            Box(
                Modifier
                    .size(40.dp)
                    .background(com.wb.mdgw.BrandTokens.BrandSealRed, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    iconFor(item.name),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    item.name,
                    fontFamily = FontFamily.Serif,
                    fontSize = 14.sp,            // P3：从 15sp 降到 14sp，与列表行高协调
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onBackground,
                    letterSpacing = 0.3.sp
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    buildString {
                        if (item.size > 0) append(Formatter.formatShortFileSize(LocalContext.current, item.size))
                        if (item.modified > 0) {
                            if (isNotEmpty()) append("  ·  ")
                            append(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(item.modified)))
                        }
                    },
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!selectionMode) Box {
                IconButton(onClick = { onMenuToggle(true) }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "更多操作")
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { onMenuToggle(false) }) {
                    DropdownMenuItem(
                        text = { Text("打开") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(18.dp)) },
                        onClick = { onMenuToggle(false); onOpen() }
                    )
                    DropdownMenuItem(
                        text = { Text("分享") },
                        leadingIcon = { Icon(Icons.Default.Share, null, Modifier.size(18.dp)) },
                        onClick = { onMenuToggle(false); onShare() }
                    )
                    if (item.isPdf) {
                        DropdownMenuItem(
                            text = { Text("加页码 / 盖章") },
                            leadingIcon = { Icon(Icons.Default.PictureAsPdf, null, Modifier.size(18.dp)) },
                            onClick = { onMenuToggle(false); onPdfProcess() }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("删除", color = MaterialTheme.colorScheme.error) },
                        leadingIcon = {
                            Icon(Icons.Default.Delete, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                        },
                        onClick = { onMenuToggle(false); onDelete() }
                    )
                }
            }
        }
    }
}

private fun iconFor(name: String): ImageVector {
    val lower = name.lowercase()
    return when {
        lower.endsWith(".pdf") -> Icons.Default.PictureAsPdf
        lower.endsWith(".ppt") || lower.endsWith(".pptx") -> Icons.Default.Slideshow
        lower.endsWith(".zip") -> Icons.Default.Folder
        lower.endsWith(".doc") || lower.endsWith(".docx") -> Icons.Default.Article
        else -> Icons.Default.Description
    }
}
