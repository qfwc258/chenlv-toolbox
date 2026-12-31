package com.wb.mdgw

import com.wb.mdgw.UI_TOUCH_TARGET

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ============================================================
// 「WORD」Tab 的全部弹窗。
//
// 原先全部内联在 WordScreen 主函数里（单函数 1000+ 行），既难定位
// 也难复用。这里按职责拆成独立 Composable：状态仍由 WordScreen 持有，
// 弹窗只负责渲染 + 回调，便于单独阅读与回归。
// ============================================================

/** 导出命名：docx / pdf / md / txt / 自定义后缀共用一套输入框。 */
@Composable
internal fun ExportNameDialog(
    kind: String,
    name: String,
    suffix: String,
    onNameChange: (String) -> Unit,
    onSuffixChange: (String) -> Unit,
    onConfirm: (kind: String, name: String, suffix: String) -> Unit,
    onDismiss: () -> Unit
) {
    val isCustom = kind == "custom"
    val ext = when (kind) {
        "pdf" -> "pdf"
        "docx" -> "docx"
        "md" -> "md"
        "txt" -> "txt"
        else -> suffix.trim().trimStart('.').ifBlank { "txt" }
    }
    val dialogTitle = when (kind) {
        "pdf" -> "导出为 PDF"
        "docx" -> "导出为 Word"
        "md" -> "导出为 Markdown"
        "txt" -> "导出为 纯文本"
        else -> "自定义导出"
    }
    val dialogIcon = when (kind) {
        "pdf" -> Icons.Default.PictureAsPdf
        "docx" -> Icons.Default.Description
        else -> Icons.Default.Article
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(dialogIcon, null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text(dialogTitle, fontWeight = FontWeight.Bold, fontSize = 16.sp) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                OutlinedTextField(value = name, onValueChange = onNameChange, label = { Text("文件名") }, singleLine = true,
                    suffix = { Text(".$ext", fontSize = 14.sp) }, modifier = Modifier.fillMaxWidth(), textStyle = TextStyle(fontSize = 14.sp))
                if (isCustom) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = suffix, onValueChange = onSuffixChange, label = { Text("自定义后缀（不含点）") }, singleLine = true,
                        suffix = { Text(".xxx", fontSize = 14.sp) }, modifier = Modifier.fillMaxWidth(), textStyle = TextStyle(fontSize = 14.sp))
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    if (kind == "md" || kind == "txt" || isCustom) "导出源 Markdown 文本到系统「下载」文件夹，可随时在结果弹窗中打开或分享"
                    else "将保存到系统「下载」文件夹，可随时在结果弹窗中打开或分享",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { Button(onClick = { onConfirm(kind, name, suffix) }) { Text("导出") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

/** 模板列表：点击应用、右侧编辑/删除，底部「存为模板 / 新建空白」。 */
@Composable
internal fun TemplateListDialog(
    templates: List<WordTemplate>,
    onApply: (WordTemplate) -> Unit,
    onEdit: (WordTemplate) -> Unit,
    onDelete: (WordTemplate) -> Unit,
    onSaveCurrent: () -> Unit,
    onNewBlank: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Description, null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("我的模板", fontWeight = FontWeight.Bold, fontSize = 16.sp) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (templates.isEmpty()) {
                    Text("暂无模板。可从当前文档「存为模板」，或「新建空白」模板。", fontSize = 12.sp, lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = UI_SPACE_CARD))
                } else {
                    LazyColumn(Modifier.height(260.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(templates, key = { it.id }) { t ->
                            Surface(
                                onClick = { onApply(t) },
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                                shape = UI_RADIUS_MD,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = UI_SPACE_CARD, vertical = 8.dp)) {
                                    Column(Modifier.weight(1f)) {
                                        Text(t.name, fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val previewLine = t.content.lineSequence().firstOrNull { it.isNotBlank() }
                                        Text(previewLine ?: "（空模板）", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Spacer(Modifier.width(6.dp))
                                    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = UI_RADIUS_SM) {
                                        Text("." + t.ext, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                    }
                                    IconButton(onClick = { onEdit(t) }, modifier = Modifier.size(UI_TOUCH_TARGET)) {
                                        Icon(Icons.Default.Edit, "编辑模板", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    IconButton(onClick = { onDelete(t) }, modifier = Modifier.size(UI_TOUCH_TARGET)) {
                                        Icon(Icons.Default.Delete, "删除模板", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("点击模板即插入到当前光标处", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onSaveCurrent) { Text("存为模板") }
                TextButton(onClick = onNewBlank) { Text("新建空白") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}

/** 模板新建 / 编辑：名称 + 类型（md / txt）+ 内容。 */
@Composable
internal fun TemplateEditDialog(
    editing: WordTemplate?,
    name: String,
    content: String,
    ext: String,
    onNameChange: (String) -> Unit,
    onContentChange: (String) -> Unit,
    onExtChange: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.EditNote, null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text(if (editing == null) "新建模板" else "编辑模板", fontWeight = FontWeight.Bold, fontSize = 16.sp) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                OutlinedTextField(value = name, onValueChange = onNameChange, label = { Text("模板名称") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), textStyle = TextStyle(fontSize = 14.sp))
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    listOf("md", "txt").forEach { e ->
                        Surface(
                            onClick = { onExtChange(e) },
                            color = if (ext == e) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                            shape = UI_RADIUS_MD,
                            modifier = Modifier.height(30.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = UI_SPACE_MD)) {
                                Text(".$e", fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                    color = if (ext == e) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                    Text("模板类型", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = content, onValueChange = onContentChange, label = { Text("模板内容") },
                    modifier = Modifier.fillMaxWidth().height(200.dp), textStyle = TextStyle(fontSize = 14.sp, fontFamily = FontFamily.Monospace))
            }
        },
        confirmButton = { Button(onClick = onSave) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

/** 保存命名：Word 文档源只能另存 .docx，Markdown 源可写回原文件。 */
@Composable
internal fun SaveNameDialog(
    name: String,
    isDocxSource: Boolean,
    hasOriginalUri: Boolean,
    onNameChange: (String) -> Unit,
    onConfirm: (name: String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Save, null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("保存文件", fontWeight = FontWeight.Bold, fontSize = 16.sp) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                OutlinedTextField(value = name, onValueChange = onNameChange, label = { Text("文件名") }, singleLine = true,
                    suffix = { Text(if (isDocxSource) ".docx" else ".md", fontSize = 14.sp) }, modifier = Modifier.fillMaxWidth(), textStyle = TextStyle(fontSize = 14.sp))
                Spacer(Modifier.height(6.dp))
                Text(
                    if (isDocxSource) "当前为 Word 文档，编辑后将另存为新的 .docx（原文件无法被覆盖写回）"
                    else if (hasOriginalUri) "保持原名将直接写回打开的文件；改名则另存为副本"
                    else "将保存到「陈律文档」文件夹",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { Button(onClick = { onConfirm(name) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

/** 公文草稿恢复（含标题与首块预览）。 */
@Composable
internal fun GovDraftRestoreDialog(
    draft: GovDoc,
    onRestore: (GovDoc) -> Unit,
    onDiscard: () -> Unit
) {
    val preview = draft.blocks.firstOrNull().let { b ->
        when (b) {
            is Block.Para -> b.runs.joinToString("") { it.text }
            is Block.Table -> "表格（${b.rows.size} 行）"
            null -> ""
        }
    }.let { if (it.length > 40) it.take(40) + "…" else it }
    AlertDialog(
        onDismissRequest = onDiscard,
        icon = { Icon(Icons.Default.Restore, null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("恢复上次未保存的公文草稿？", fontWeight = FontWeight.Bold, fontSize = 16.sp) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text("标题：${draft.title.ifBlank { "（未命名）" }}", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(6.dp))
                Text(if (preview.isNotBlank()) preview else "（空草稿）", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                Text("检测到上次退出前自动保存的公文草稿，可一键恢复继续编辑", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { Button(onClick = { onRestore(draft) }) { Text("恢复草稿") } },
        dismissButton = { TextButton(onClick = onDiscard) { Text("丢弃") } }
    )
}

/**
 * 就地编辑：整段改写 / 按字段拆分两种模式。
 * 带格式（下划线 / 粗 / 斜）的 run 在整段模式下保持原样，避免下划线丢失。
 */
@Composable
internal fun InPlaceEditDialog(
    target: EditTarget,
    runs: List<TextRun>,
    onApplySingle: (String) -> Unit,
    onApplyGroups: (List<String>) -> Unit,
    onOpenFindReplace: () -> Unit,
    onDismiss: () -> Unit
) {
    val groups = remember(target) { groupRuns(runs) }
    val hasFormat = runs.any { it.bold || it.italic || it.underline }
    // 默认按字段拆分：打开 Word 时自动识别并集中填写，未识别字段点开此处也能逐项补改
    var splitMode by remember(target) { mutableStateOf(true) }
    var fullText by remember(target) { mutableStateOf(runs.joinToString("") { it.text }) }
    var groupTexts by remember(target) { mutableStateOf(groups.map { it.text }) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (target.row >= 0) "编辑单元格" else "编辑文字", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                if (groups.size > 1) {
                    Text("按字段拆分", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(4.dp))
                    Switch(checked = splitMode, onCheckedChange = { splitMode = it }, modifier = Modifier.height(20.dp))
                }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).fillMaxWidth()) {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), shape = UI_RADIUS_SM, modifier = Modifier.fillMaxWidth().padding(bottom = UI_SPACE_CARD)) {
                    Text("整段内容：${runs.joinToString("") { it.text }}", fontSize = 11.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(UI_SPACE_CARD))
                }
                Column(Modifier.fillMaxWidth().padding(bottom = UI_SPACE_CARD)) {
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                        FmtChip("全局查找替换", false, onOpenFindReplace)
                    }
                    Text("提示：修改文字后点「保存」即可写入并刷新预览。", fontSize = 11.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                }
                if (splitMode) {
                    groups.forEachIndexed { gi, g ->
                        if (g.bold || g.italic || g.underline) {
                            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (g.underline) StyleTag("下划线")
                                if (g.bold) StyleTag("粗体")
                                if (g.italic) StyleTag("斜体")
                            }
                        }
                        OutlinedTextField(value = groupTexts[gi], onValueChange = { newVal -> groupTexts = groupTexts.toMutableList().also { it[gi] = newVal } },
                            modifier = Modifier.fillMaxWidth().padding(bottom = UI_SPACE_CARD), singleLine = false, shape = UI_RADIUS_MD, textStyle = TextStyle(fontSize = 14.sp))
                    }
                } else {
                    if (hasFormat) {
                        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (runs.any { it.underline }) StyleTag("下划线")
                            if (runs.any { it.bold }) StyleTag("粗体")
                            if (runs.any { it.italic }) StyleTag("斜体")
                        }
                        Text("带格式的字段会保持原样（下划线不丢失）；如需单独改某个字段的长度，打开右上角「按字段拆分」。", fontSize = 11.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
                    }
                    OutlinedTextField(value = fullText, onValueChange = { fullText = it }, modifier = Modifier.fillMaxWidth(), singleLine = false, minLines = 3, shape = UI_RADIUS_MD, textStyle = TextStyle(fontSize = 14.sp))
                }
            }
        },
        confirmButton = {
            Button(onClick = { if (splitMode) onApplyGroups(groupTexts) else onApplySingle(fullText) }, shape = UI_BTN_RADIUS) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

/**
 * 全文待填字段集中填写面板。
 *
 * 由 [WordFieldScanner] 扫描得到全文档字段，一次填完保存；
 * 每行提供「编辑本段」跳转 [InPlaceEditDialog]，供漏识别字段在原文上下文里补改。
 */
@Composable
internal fun WordFieldsDialog(
    fields: List<WordField>,
    options: FieldScanOptions,
    onOptionsChange: (FieldScanOptions) -> Unit,
    onRescan: () -> Unit,
    onIgnore: (String) -> Unit,
    onRestoreIgnored: () -> Unit,
    ignoredCount: Int,
    onEditParagraph: (EditTarget) -> Unit,
    onSave: (Map<String, String>) -> Unit,
    onDismiss: () -> Unit
) {
    var values by remember { mutableStateOf(mapOf<String, String>()) }
    var onlyChanged by remember { mutableStateOf(false) }
    val ids = fields.map { it.id }
    LaunchedEffect(ids) {
        val current = values.toMutableMap()
        current.keys.retainAll(ids.toSet())
        fields.forEach { current.putIfAbsent(it.id, it.value) }
        values = current
    }
    val changedCount = fields.count { values[it.id] != null && values[it.id] != it.value }
    val shown = if (onlyChanged) fields.filter { values[it.id] != null && values[it.id] != it.value } else fields

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("待填字段 (${fields.size})", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = onRescan) { Text("重新识别", fontSize = 12.sp) }
            }
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FmtChip("下划线", options.includeUnderline) {
                        onOptionsChange(options.copy(includeUnderline = !options.includeUnderline))
                    }
                    FmtChip("占位符", options.includePlaceholder) {
                        onOptionsChange(options.copy(includePlaceholder = !options.includePlaceholder))
                    }
                    FmtChip("装饰线", options.includeDecoration) {
                        onOptionsChange(options.copy(includeDecoration = !options.includeDecoration))
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("只看已修改", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f))
                    Switch(checked = onlyChanged, onCheckedChange = { onlyChanged = it }, modifier = Modifier.height(20.dp))
                }
                if (ignoredCount > 0) {
                    TextButton(onClick = onRestoreIgnored, modifier = Modifier.height(28.dp)) {
                        Text("恢复已忽略的 $ignoredCount 处字段", fontSize = 11.sp)
                    }
                }
                Text(
                    "按顺序汇总全文可替换字段；未识别的位置可点预览文字逐处修改。",
                    fontSize = 11.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = UI_SPACE_CARD)
                )
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    if (shown.isEmpty()) {
                        Text(
                            if (fields.isEmpty()) "未识别到待填字段，可直接点击文档中的文字修改。"
                            else "暂无已修改的字段",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = UI_SPACE_CARD)
                        )
                    }
                    shown.forEach { f ->
                        Column(Modifier.fillMaxWidth().padding(bottom = UI_SPACE_CARD)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(f.label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Spacer(Modifier.width(4.dp))
                                StyleTag(if (f.kind == WordFieldKind.UNDERLINE) "下划线" else "占位符")
                                TextButton(onClick = { onEditParagraph(f.target) }, modifier = Modifier.height(28.dp)) {
                                    Text("编辑本段", fontSize = 11.sp)
                                }
                                TextButton(onClick = { onIgnore(f.id) }, modifier = Modifier.height(28.dp)) {
                                    Text("忽略", fontSize = 11.sp)
                                }
                            }
                            OutlinedTextField(
                                value = values[f.id] ?: f.value,
                                onValueChange = { v -> values = values + (f.id to v) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                shape = UI_RADIUS_MD,
                                textStyle = TextStyle(fontSize = 14.sp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(values) }, shape = UI_BTN_RADIUS) {
                Text(if (changedCount > 0) "全部保存 ($changedCount)" else "完成")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

/** 全局查找替换：对全文（含表格）生效。 */
@Composable
internal fun FindReplaceDialog(
    findText: String,
    replaceText: String,
    onFindChange: (String) -> Unit,
    onReplaceChange: (String) -> Unit,
    onReplaceAll: (find: String, replace: String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("全局查找替换", fontWeight = FontWeight.Bold, fontSize = 16.sp) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                OutlinedTextField(value = findText, onValueChange = onFindChange,
                    label = { Text("查找") }, singleLine = true, shape = UI_RADIUS_MD, modifier = Modifier.fillMaxWidth().padding(bottom = UI_SPACE_CARD))
                OutlinedTextField(value = replaceText, onValueChange = onReplaceChange,
                    label = { Text("替换为") }, singleLine = true, shape = UI_RADIUS_MD, modifier = Modifier.fillMaxWidth())
                Text("替换对全文生效（含表格），每个 run 内独立匹配。", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            // 替换计数与 Snackbar 提示由调用方处理（它持有 SnackbarHostState）
            Button(onClick = { onReplaceAll(findText, replaceText) }) { Text("全部替换") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

// ============================================================
// 弹窗内用到的小组件（原先在 WordScreen.kt 内，随弹窗一起迁出）
// ============================================================

@Composable
internal fun StyleTag(label: String) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = UI_RADIUS_SM) {
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
    }
}

/** 可点选小标签（如「全局查找替换」入口）：点击回调 [onClick] */
@Composable
internal fun FmtChip(text: String, active: Boolean, onClick: () -> Unit) {
    val bg = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    val fg = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Surface(
        color = bg,
        shape = UI_RADIUS_SM,
        modifier = Modifier.clip(UI_RADIUS_SM).clickable(onClick = onClick)
    ) {
        Text(
            text, fontSize = 12.sp, color = fg,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = UI_SPACE_CARD, vertical = 5.dp)
        )
    }
}
