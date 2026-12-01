package com.wb.mdgw.batch

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wb.mdgw.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * 通用批量生成浮层：三板块（证据目录 / 生成文书 / 要素式文书）复用。
 *
 * 职责：案件批次增删改名、从当前表单加入、JSON/CSV/XLSX 导入导出、
 * 逐案调用板块提供的生成回调、进度与结果汇总。
 * 板块只需提供 [config]（快照序列化 + 单案生成回调），不感知本浮层内部状态。
 */
data class BatchSheetConfig(
    val kind: String,
    /** 板块标题（如「证据目录」） */
    val title: String,
    /** 取当前表单快照 JSON；null 表示当前无可加入内容 */
    val currentSnapshot: () -> String?,
    /** 从快照 JSON 推断案件名（如委托人/案件名），空则用户填 */
    val suggestName: (String) -> String = { "" },
    /** 生成单个案件：入参案件 + 输出子目录，返回产物文件名；抛异常视为失败 */
    val generateOne: suspend (BatchCase, String) -> String,
    /** CSV/XLSX 多列模式下的字段→快照映射（导入用） */
    val snapshotOfColumns: ((Map<String, String>) -> String?)? = null,
    /** 快照→CSV 列映射（导出用）；为 null 时导出菜单不提供 CSV */
    val columnsOfSnapshot: ((String) -> Map<String, String>)? = null,
    /** 导出批次 JSON 的提示文案 */
    val exportHint: String = "批次 JSON（含各案件快照，可再次导入）"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatchSheet(config: BatchSheetConfig, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(config.kind) { batchStoreOf(config.kind) }
    var batch by remember(config.kind) { mutableStateOf(store.load(context)) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var editName by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var resultText by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    var exportMenu by remember { mutableStateOf(false) }

    fun persist(next: Batch) {
        batch = next
        store.save(context, next)
    }

    fun addCurrent() {
        val snapshot = config.currentSnapshot() ?: run {
            Toast.makeText(context, "当前表单为空，请先填写", Toast.LENGTH_SHORT).show()
            return
        }
        val case = BatchCase(
            id = UUID.randomUUID().toString(),
            name = config.suggestName(snapshot).ifBlank { "案件${batch.cases.size + 1}" },
            snapshot = snapshot
        )
        persist(batch.copy(cases = batch.cases + case))
        resultText = ""
    }

    fun addBlank() {
        val case = BatchCase(
            id = UUID.randomUUID().toString(),
            name = "案件${batch.cases.size + 1}",
            snapshot = "{}"
        )
        persist(batch.copy(cases = batch.cases + case))
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val picked = runCatching {
                val name = FileUtils.displayName(context, uri)
                val bytes = FileUtils.readBytes(context, uri)
                BatchImport.parse(bytes, name, config.kind, config.snapshotOfColumns)
            }.getOrElse { BatchImport.Parsed(config.kind, emptyList(), "读取失败：${it.message}") }
            withContext(Dispatchers.Main) {
                if (picked.error != null) {
                    Toast.makeText(context, picked.error, Toast.LENGTH_LONG).show()
                } else {
                    val added = picked.rows.map {
                        BatchCase(UUID.randomUUID().toString(), it.name, it.snapshot)
                    }
                    persist(batch.copy(cases = batch.cases + added))
                    Toast.makeText(context, "已导入 ${added.size} 个案件", Toast.LENGTH_SHORT).show()
                    resultText = ""
                }
            }
        }
    }

    fun exportJson() {
        if (batch.cases.isEmpty()) {
            Toast.makeText(context, "批次为空", Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch(Dispatchers.IO) {
            val text = BatchImport.export(batch)
            val name = "批量_${config.title}_${System.currentTimeMillis() / 1000}.json"
            val saved = FileUtils.saveToDownloads(context, name, text.toByteArray(), "application/json")
            withContext(Dispatchers.Main) {
                Toast.makeText(context, "已导出：${saved.displayPath}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun exportCsv() {
        val mapper = config.columnsOfSnapshot
        if (mapper == null) {
            Toast.makeText(context, "本板块暂不支持 CSV 导出", Toast.LENGTH_SHORT).show()
            return
        }
        if (batch.cases.isEmpty()) {
            Toast.makeText(context, "批次为空", Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch(Dispatchers.IO) {
            val text = BatchImport.exportCsv(batch, mapper)
            val name = "批量_${config.title}_${System.currentTimeMillis() / 1000}.csv"
            val saved = FileUtils.saveToDownloads(context, name, text.toByteArray(Charsets.UTF_8), "text/csv")
            withContext(Dispatchers.Main) {
                Toast.makeText(context, "已导出：${saved.displayPath}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun generateAll() {
        val targets = batch.enabledCases
        if (targets.isEmpty()) {
            Toast.makeText(context, "没有勾选的案件", Toast.LENGTH_SHORT).show()
            return
        }
        busy = true
        progress = 0
        resultText = ""
        val subDir = "批量_${config.title}_${System.currentTimeMillis() / 1000}"
        scope.launch(Dispatchers.IO) {
            val ok = mutableListOf<String>()
            val fail = mutableListOf<String>()
            targets.forEachIndexed { i, case ->
                withContext(Dispatchers.Main) { progress = i + 1 }
                runCatching { config.generateOne(case, subDir) }
                    .onSuccess { ok += "${case.displayName} → $it" }
                    .onFailure { fail += "${case.displayName}：${it.message ?: "失败"}" }
            }
            val summary = buildString {
                append("成功 ${ok.size} / ${targets.size}\n")
                ok.take(20).forEach { append("✓ $it\n") }
                if (fail.isNotEmpty()) {
                    append("\n失败 ${fail.size}：\n")
                    fail.take(10).forEach { append("✗ $it\n") }
                }
                append("\n保存位置：下载 / 陈律文档 / $subDir")
            }
            withContext(Dispatchers.Main) {
                busy = false
                resultText = summary
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, windowInsets = WindowInsets(0, 0, 0, 0)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f).padding(horizontal = 16.dp)) {
            // 标题
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = BrandTokens.BrandParchment, modifier = Modifier.size(28.dp)) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.LinearScale, contentDescription = null, tint = BrandTokens.BrandBronze,
                            modifier = Modifier.size(16.dp))
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text("批量生成 · ${config.title}", style = BrandTokens.SECTION_STYLE,
                    color = BrandTokens.BrandInk, modifier = Modifier.weight(1f))
                Text("${batch.enabledCases.size}/${batch.cases.size} 案", style = BrandTokens.AUX_STYLE,
                    color = BrandTokens.BrandBronze)
                IconButton(onClick = onDismiss, modifier = Modifier.size(UI_TOUCH_TARGET)) {
                    Icon(Icons.Default.Close, contentDescription = "关闭")
                }
            }

            HorizontalDivider(color = BrandTokens.Hairline.copy(alpha = 0.4f))

            // 操作行
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(UI_SPACE_SM)) {
                ActionChip(Icons.Default.Add, "当前表单加入", ::addCurrent)
                ActionChip(Icons.Default.NoteAdd, "空案件", ::addBlank)
                ActionChip(Icons.Default.FileUpload, "导入", { importLauncher.launch("*/*") })
                Box {
                    ActionChip(Icons.Default.FileDownload, "导出") { exportMenu = true }
                    DropdownMenu(expanded = exportMenu, onDismissRequest = { exportMenu = false }) {
                        DropdownMenuItem(text = { Text("JSON 备份", style = BrandTokens.BODY_STYLE) },
                            leadingIcon = { Icon(Icons.Default.DataObject, null, modifier = Modifier.size(18.dp)) },
                            onClick = { exportMenu = false; exportJson() })
                        DropdownMenuItem(text = { Text("CSV（Excel 可编辑）", style = BrandTokens.BODY_STYLE) },
                            leadingIcon = { Icon(Icons.Default.GridOn, null, modifier = Modifier.size(18.dp)) },
                            enabled = config.columnsOfSnapshot != null,
                            onClick = { exportMenu = false; exportCsv() })
                    }
                }
            }
            Text("导入支持 JSON / CSV / XLSX；导出可选 JSON 备份或 CSV（Excel 可直接打开，列头为字段 key）。",
                style = BrandTokens.AUX_STYLE, color = MaterialTheme.colorScheme.onSurfaceVariant)

            // 案件列表
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(UI_SPACE_SM)) {
                itemsIndexed(batch.cases, key = { _, c -> c.id }) { i, case ->
                    CaseRow(
                        index = i + 1,
                        case = case,
                        editing = editingId == case.id,
                        editName = editName,
                        onEditName = { editName = it },
                        onStartEdit = { editingId = case.id; editName = case.name },
                        onCommitEdit = {
                            if (editingId == case.id) {
                                persist(batch.copy(cases = batch.cases.map {
                                    if (it.id == case.id) it.copy(name = editName.ifBlank { case.name }) else it
                                }))
                            }
                            editingId = null
                        },
                        onToggle = {
                            persist(batch.copy(cases = batch.cases.map {
                                if (it.id == case.id) it.copy(enabled = !it.enabled) else it
                            }))
                        },
                        onDelete = {
                            persist(batch.copy(cases = batch.cases.filterNot { it.id == case.id }))
                        }
                    )
                }
                if (batch.cases.isEmpty()) {
                    item {
                        Text("批次为空：先把当前表单「加入」，或导入 JSON/CSV/XLSX。",
                            style = BrandTokens.BODY_STYLE, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(UI_SPACE_MD))
                    }
                }
            }

            // 结果汇总
            if (resultText.isNotBlank()) {
                Surface(shape = UI_RADIUS_MD, color = BrandTokens.BrandParchment,
                    modifier = Modifier.fillMaxWidth()) {
                    Text(resultText, style = BrandTokens.AUX_STYLE, color = BrandTokens.BrandInk,
                        modifier = Modifier.padding(UI_SPACE_CARD))
                }
            }

            // 底部按钮
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(UI_SPACE_SM)) {
                OutlinedButton(onClick = { confirmClear = true },
                    modifier = Modifier.weight(0.4f).height(UI_PRIMARY_BUTTON_HEIGHT), shape = UI_BTN_RADIUS) {
                    Text("清空", style = BrandTokens.BODY_STYLE)
                }
                Button(onClick = ::generateAll, enabled = !busy && batch.enabledCases.isNotEmpty(),
                    modifier = Modifier.weight(1f).height(UI_PRIMARY_BUTTON_HEIGHT), shape = UI_BTN_RADIUS) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary)
                        Spacer(Modifier.width(UI_SPACE_SM))
                        Text("生成中 ${progress}/${batch.enabledCases.size}", style = BrandTokens.BODY_STYLE)
                    } else {
                        Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(UI_SPACE_SM))
                        Text("批量生成 ${batch.enabledCases.size} 案", style = BrandTokens.BODY_STYLE)
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空批次？") },
            text = { Text("将删除本板块已加入的全部案件（不影响已生成的文书）。") },
            confirmButton = { TextButton(onClick = { confirmClear = false; persist(Batch(kind = config.kind)) }) { Text("清空") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun ActionChip(icon: ImageVector, label: String, onClick: () -> Unit) {
    Surface(shape = UI_RADIUS_SM, color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.clickable(onClick = onClick)) {
        Row(Modifier.height(UI_TOUCH_TARGET).padding(horizontal = UI_SPACE_SM),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(UI_SPACE_XS))
            Text(label, style = BrandTokens.AUX_STYLE, maxLines = 1)
        }
    }
}

@Composable
private fun CaseRow(
    index: Int,
    case: BatchCase,
    editing: Boolean,
    editName: String,
    onEditName: (String) -> Unit,
    onStartEdit: () -> Unit,
    onCommitEdit: () -> Unit,
    onToggle: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(shape = UI_RADIUS_MD, color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = UI_SPACE_CARD, vertical = UI_SPACE_XS),
            verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = case.enabled, onCheckedChange = { onToggle() },
                modifier = Modifier.size(UI_TOUCH_TARGET))
            Text("$index.", style = BrandTokens.AUX_STYLE, color = BrandTokens.BrandBronze)
            Spacer(Modifier.width(UI_SPACE_XS))
            if (editing) {
                OutlinedTextField(value = editName, onValueChange = onEditName,
                    singleLine = true, modifier = Modifier.weight(1f),
                    textStyle = BrandTokens.BODY_STYLE)
                IconButton(onClick = onCommitEdit, modifier = Modifier.size(UI_TOUCH_TARGET)) {
                    Icon(Icons.Default.Check, contentDescription = "确定")
                }
            } else {
                Text(case.displayName, style = BrandTokens.BODY_STYLE, modifier = Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onClick = onStartEdit, modifier = Modifier.size(UI_TOUCH_TARGET)) {
                    Icon(Icons.Default.Edit, contentDescription = "改名", modifier = Modifier.size(18.dp))
                }
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(UI_TOUCH_TARGET)) {
                Icon(Icons.Default.Delete, contentDescription = "删除", modifier = Modifier.size(18.dp))
            }
        }
    }
}
