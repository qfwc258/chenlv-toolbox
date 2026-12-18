package com.wb.mdgw.notes

import com.wb.mdgw.UI_SPACE_CARD

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wb.mdgw.BrandTokens
import com.wb.mdgw.SegmentedTabs
import com.wb.mdgw.UI_RADIUS_MD
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 便签模块：富文本 + 图片。点卡片进详情页（只读、显示全部内容），详情页点编辑按钮才进入编辑。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteScreen(
    onBack: () -> Unit,
    initialTarget: Pair<String, String>? = null,
    registerNestedBack: ((() -> Boolean)?) -> Unit = {}
) {
    val context = LocalContext.current
    var notes by remember { mutableStateOf(NoteStore.load(context)) }
    var keyword by remember { mutableStateOf("") }
    // 0 = 便签，1 = 日程（数据各自独立，互不污染）；从全局搜索进入时定位到目标标签
    var tab by remember { mutableIntStateOf(0) }
    var schedules by remember { mutableStateOf(ScheduleStore.load(context)) }
    var confirmDeleteSchedule by remember { mutableStateOf<Schedule?>(null) }
    // 查看的便签 id；编辑中的便签 id（null 表示不在编辑）
    var viewingId by remember { mutableStateOf<String?>(null) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var isNew by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<StickyNote?>(null) }
    var editingSchedule by remember { mutableStateOf<Schedule?>(null) }

    // 统一返回：编辑/详情/日程编辑时先退一层，系统返回键与子页返回按钮共用
    val handleBack: () -> Boolean = {
        when {
            editingId != null -> { editingId = null; true }
            viewingId != null -> { viewingId = null; true }
            editingSchedule != null -> { editingSchedule = null; true }
            else -> false // 列表页，交还全局返回主页
        }
    }
    val currentBack by rememberUpdatedState(handleBack)
    DisposableEffect(registerNestedBack) {
        registerNestedBack { currentBack() }
        onDispose { registerNestedBack(null) }
    }

    // 页面常驻：每次从全局搜索带入新目标时重新定位（不能只靠 remember 初值）
    LaunchedEffect(initialTarget) {
        if (initialTarget != null) {
            val (kind, id) = initialTarget
            if (kind == "schedule") {
                tab = 1
                editingSchedule = ScheduleStore.load(context).firstOrNull { it.id == id }
            } else if (kind == "note") {
                tab = 0
                viewingId = id
            }
        }
    }

    fun persist(list: List<StickyNote>) {
        val deduped = list.dedupeById()
        notes = deduped
        NoteStore.save(context, deduped)
    }

    fun persistSchedules(list: List<Schedule>) {
        val deduped = list.dedupeById()
        schedules = deduped
        ScheduleStore.save(context, deduped)
    }

    val filtered = remember(notes, keyword) {
        if (keyword.isBlank()) notes
        else notes.filter {
            it.title.contains(keyword, true) || NoteHtml.plainText(it.content, 1000).contains(keyword, true)
        }
    }
    val scheduleFiltered = remember(schedules, keyword) {
        if (keyword.isBlank()) schedules
        else schedules.filter {
            it.title.contains(keyword, true) || it.note.contains(keyword, true)
        }
    }

    when {
        // ---------- 编辑页 ----------
        editingId != null -> {
            val note = notes.firstOrNull { it.id == editingId }
            if (note == null) {
                editingId = null
            } else {
                key(note.id) {
                NoteEditorScreen(
                    note = note,
                    isNew = isNew,
                    onBack = { editingId = null },
                    onSave = { title, html ->
                        val updated = note.copy(
                            title = title.trim().ifBlank { "未命名便签" },
                            content = html,
                            updatedAt = System.currentTimeMillis()
                        )
                        // 统一 upsert：新建时 created 已在列表中，不能再无条件下插入同 id 副本
                        persist(notes.upsert(updated))
                        editingId = null
                        viewingId = updated.id
                        Toast.makeText(context, if (isNew) "便签已新建" else "便签已保存", Toast.LENGTH_SHORT).show()
                    }
                )
                }
            }
        }

        // ---------- 详情页 ----------
        viewingId != null -> {
            val note = notes.firstOrNull { it.id == viewingId }
            if (note == null) {
                viewingId = null
            } else {
                NoteDetailScreen(
                    note = note,
                    onBack = { viewingId = null },
                    onEdit = { editingId = note.id; isNew = false },
                    onTogglePin = {
                        persist(notes.map { if (it.id == note.id) it.copy(pinned = !it.pinned) else it })
                    },
                    onDelete = { confirmDelete = note }
                )
            }
        }

        // ---------- 列表页 ----------
        else -> {
            Scaffold(
                containerColor = BrandTokens.BrandPaper,
                topBar = {
                    TopAppBar(
                        title = {
                            Text(
                                if (tab == 0) "便签" else "日程",
                                style = BrandTokens.BrandTopBarTitleStyle.copy(fontSize = BrandTokens.TYPE_TITLE_SP.sp)
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                            }
                        },
                        actions = {
                            Text(
                                "${if (tab == 0) notes.size else schedules.size} 条",
                                fontSize = 11.sp, color = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.padding(end = 12.dp)
                            )
                        },
                        colors = BrandTokens.BrandTopAppBarColors
                    )
                },
                floatingActionButton = {
                    FloatingActionButton(onClick = {
                        if (tab == 0) {
                            val created = NoteStore.newNote()
                            persist(notes.upsert(created))
                            editingId = created.id
                            isNew = true
                        } else {
                            editingSchedule = ScheduleStore.newSchedule()
                        }
                    }) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = if (tab == 0) "新建便签" else "新建日程"
                        )
                    }
                }
            ) { pad ->
                Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 12.dp)) {
                    SegmentedTabs(
                        items = listOf("便签" to Icons.Default.EditNote, "日程" to Icons.Default.Event),
                        selectedIndex = tab,
                        onSelect = { tab = it },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                    OutlinedTextField(
                        value = keyword,
                        onValueChange = { keyword = it },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        placeholder = {
                            Text(
                                if (tab == 0) "搜索便签（标题或内容）" else "搜索日程（标题或备注）",
                                fontSize = 12.sp
                            )
                        },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        singleLine = true,
                        shape = UI_RADIUS_MD
                    )
                    if (tab == 1) {
                        // ---------- 日程列表 ----------
                        if (scheduleFiltered.isEmpty()) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(
                                    if (keyword.isNotBlank()) "没有匹配的日程" else "还没有日程，点右下角 + 新建",
                                    fontSize = 13.sp, color = MaterialTheme.colorScheme.outline
                                )
                            }
                        } else {
                            ScheduleList(
                                items = scheduleFiltered,
                                onToggleDone = { s -> persistSchedules(schedules.upsert(s.copy(done = !s.done))) },
                                onEdit = { editingSchedule = it },
                                onDelete = { confirmDeleteSchedule = it }
                            )
                        }
                    } else if (filtered.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                if (keyword.isNotBlank()) "没有匹配的便签" else "还没有便签，点右下角 + 新建",
                                fontSize = 13.sp, color = MaterialTheme.colorScheme.outline
                            )
                        }
                    } else {
                        LazyVerticalStaggeredGrid(
                            columns = StaggeredGridCells.Fixed(2),
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalItemSpacing = 8.dp
                        ) {
                            // key 带上位置后缀：即使历史数据里仍残留重复 id 也不会触发 LazyGrid 崩溃
                            itemsIndexed(filtered, key = { index, note -> "${note.id}#$index" }) { _, note ->
                                NoteCard(
                                    note = note,
                                    onClick = { viewingId = note.id },
                                    onTogglePin = {
                                        persist(notes.map { if (it.id == note.id) it.copy(pinned = !it.pinned) else it })
                                    },
                                    onDelete = { confirmDelete = note }
                                )
                            }
                            item { Spacer(Modifier.height(72.dp)) }
                        }
                    }
                }
            }
        }
    }

    confirmDelete?.let { note ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("删除便签") },
            text = { Text("确定删除「${note.title}」吗？删除后不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    persist(notes.filter { it.id != note.id })
                    if (viewingId == note.id) viewingId = null
                    confirmDelete = null
                    Toast.makeText(context, "便签已删除", Toast.LENGTH_SHORT).show()
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("取消") } }
        )
    }

    editingSchedule?.let { item ->
        ScheduleEditorDialog(
            initial = item,
            onDismiss = { editingSchedule = null },
            onSave = { saved ->
                persistSchedules(schedules.upsert(saved))
                editingSchedule = null
                Toast.makeText(context, "日程已保存", Toast.LENGTH_SHORT).show()
            }
        )
    }

    confirmDeleteSchedule?.let { item ->
        AlertDialog(
            onDismissRequest = { confirmDeleteSchedule = null },
            title = { Text("删除日程") },
            text = { Text("确定删除「${item.title}」吗？删除后不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    persistSchedules(schedules.filter { it.id != item.id })
                    confirmDeleteSchedule = null
                    Toast.makeText(context, "日程已删除", Toast.LENGTH_SHORT).show()
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteSchedule = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun NoteCard(
    note: StickyNote,
    onClick: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    val preview = remember(note.content) { NoteHtml.plainText(note.content, 160) }
    val hasImg = remember(note.content) { NoteHtml.hasImage(note.content) }
    Column(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f), UI_RADIUS_MD)
            .clickable(onClick = onClick)
            .padding(UI_SPACE_CARD)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                note.title, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onTogglePin, modifier = Modifier.size(24.dp)) {
                Icon(
                    Icons.Default.PushPin,
                    contentDescription = if (note.pinned) "取消置顶" else "置顶",
                    tint = if (note.pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
        if (preview.isNotBlank()) {
            Text(preview, fontSize = 11.sp, maxLines = 6, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp))
        }
        if (hasImg) {
            Text("🖼 含图片", fontSize = 10.sp, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 4.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            if (note.updatedAt > 0) {
                Text(dateFormat.format(Date(note.updatedAt)), fontSize = BrandTokens.TYPE_BADGE_SP.sp,
                    color = MaterialTheme.colorScheme.outline, modifier = Modifier.weight(1f))
            } else {
                Spacer(Modifier.weight(1f))
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Default.Delete, contentDescription = "删除",
                    tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(15.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NoteDetailScreen(
    note: StickyNote,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val images = remember(note.content) { NoteHtml.extractImages(note.content) }
    var showImagePicker by remember { mutableStateOf(false) }

    fun copyImageAt(index: Int) {
        val ok = NoteClipboard.copyImage(context, images[index], index)
        Toast.makeText(context, if (ok) "图片已复制，可粘贴到微信 / Word" else "图片复制失败",
            if (ok) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
    }

    Scaffold(
        containerColor = BrandTokens.BrandPaper,
        topBar = {
            TopAppBar(
                title = { Text(note.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = BrandTokens.BrandTopBarTitleStyle.copy(fontSize = BrandTokens.TYPE_TITLE_SP.sp)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (images.isNotEmpty()) {
                        IconButton(onClick = {
                            if (images.size == 1) copyImageAt(0) else showImagePicker = true
                        }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "复制图片",
                                tint = BrandTokens.BrandRed)
                        }
                    }
                    IconButton(onClick = onTogglePin) {
                        Icon(Icons.Default.PushPin, contentDescription = if (note.pinned) "取消置顶" else "置顶",
                            tint = if (note.pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    }
                    IconButton(onClick = onEdit) {
                        Icon(Icons.Default.Edit, contentDescription = "编辑")
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.Delete, contentDescription = "删除", tint = MaterialTheme.colorScheme.error)
                    }
                },
                colors = BrandTokens.BrandTopAppBarColors
            )
        }
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (note.content.isBlank()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("（空白便签，点右上角编辑）", fontSize = 13.sp, color = MaterialTheme.colorScheme.outline)
                }
            } else {
                RichTextView(html = note.content, modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp))
            }
        }
    }

    if (showImagePicker) {
        val thumbnails = remember(images) { images.map { NoteHtml.decodeThumbnail(it) } }
        AlertDialog(
            onDismissRequest = { showImagePicker = false },
            title = { Text("复制哪张图片？") },
            text = {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    itemsIndexed(images) { i, _ ->
                        TextButton(
                            onClick = { showImagePicker = false; copyImageAt(i) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val bmp = thumbnails.getOrNull(i)
                                if (bmp != null) {
                                    Image(
                                        bmp.asImageBitmap(),
                                        contentDescription = "图片 ${i + 1} 缩略图",
                                        modifier = Modifier.size(56.dp).clip(UI_RADIUS_MD),
                                        contentScale = ContentScale.Crop
                                    )
                                } else {
                                    Box(
                                        Modifier.size(56.dp).clip(UI_RADIUS_MD)
                                            .background(MaterialTheme.colorScheme.surfaceVariant),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("图", fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                Spacer(Modifier.width(UI_SPACE_CARD))
                                Text("图片 ${i + 1}", style = BrandTokens.BODY_STYLE,
                                    modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showImagePicker = false }) { Text("取消") } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NoteEditorScreen(
    note: StickyNote,
    isNew: Boolean,
    onBack: () -> Unit,
    onSave: (String, String) -> Unit
) {
    val context = LocalContext.current
    var title by remember { mutableStateOf(note.title) }
    var html by remember { mutableStateOf(note.content) }
    val controller = rememberRichTextController()
    var confirmLeave by remember { mutableStateOf(false) }

    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        val dataUri = NoteHtml.imageToDataUri(context, uri)
        if (dataUri != null) {
            controller.insertImage(dataUri)
        } else {
            Toast.makeText(context, "图片读取失败", Toast.LENGTH_SHORT).show()
        }
    }

    fun save() {
        controller.currentHtml { result ->
            onSave(title, result.ifBlank { html })
        }
    }

    Scaffold(
        containerColor = BrandTokens.BrandPaper,
        topBar = {
            TopAppBar(
                title = { Text(if (isNew) "新建便签" else "编辑便签",
                    style = BrandTokens.BrandTopBarTitleStyle.copy(fontSize = BrandTokens.TYPE_TITLE_SP.sp)) },
                navigationIcon = {
                    IconButton(onClick = { confirmLeave = true }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(onClick = { save() }) { Text("保存") }
                },
                colors = BrandTokens.BrandTopAppBarColors
            )
        }
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 12.dp)) {
            OutlinedTextField(
                value = title, onValueChange = { title = it },
                label = { Text("标题", fontSize = 11.sp) },
                singleLine = true, modifier = Modifier.fillMaxWidth(), shape = UI_RADIUS_MD
            )
            Spacer(Modifier.height(8.dp))
            RichTextToolbar(
                onPickImage = { pickLauncher.launch("image/*") },
                onCommand = { cmd, value ->
                    controller.webView?.evaluateJavascript("exec('$cmd','$value')", null)
                }
            )
            Spacer(Modifier.height(8.dp))
            RichTextEditor(
                initialHtml = NoteHtml.wrapForEdit(note.content),
                controller = controller,
                onHtmlChange = { html = it },
                modifier = Modifier.fillMaxWidth().weight(1f)
                    .background(MaterialTheme.colorScheme.surface, UI_RADIUS_MD)
            )
        }
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("放弃编辑？") },
            text = { Text("未保存的内容将丢失。") },
            confirmButton = { TextButton(onClick = { confirmLeave = false; onBack() }) { Text("放弃") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { confirmLeave = false; save() }) { Text("保存") }
                    TextButton(onClick = { confirmLeave = false }) { Text("继续编辑") }
                }
            }
        )
    }
}
