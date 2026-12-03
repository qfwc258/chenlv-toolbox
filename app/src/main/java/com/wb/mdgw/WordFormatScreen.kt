package com.wb.mdgw

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 排版方案库：保存多套 Word 排版格式，一键应用、编辑、删除。
 * Word 页与 AI 助手导出共用「当前生效方案」（通过 AppSettings.currentFormatId）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WordFormatScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var profiles by remember { mutableStateOf(WordFormatStore.load(context)) }
    var currentId by remember { mutableStateOf(AppSettings.currentFormatId.value) }
    var editing by remember { mutableStateOf<WordFormatProfile?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<WordFormatProfile?>(null) }

    fun persist() = WordFormatStore.save(context, profiles)

    fun apply(p: WordFormatProfile) {
        AppSettings.applyWordFormat(context, p)
        currentId = p.id
        Toast.makeText(context, "已应用方案「${p.name}」", Toast.LENGTH_SHORT).show()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("排版方案", style = BrandTokens.BrandTopBarTitleStyle.copy(fontSize = BrandTokens.TYPE_TITLE_SP.sp)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") } },
                actions = {
                    IconButton(onClick = {
                        editing = WordFormatOps.fromCurrent(
                            name = "新方案",
                            spec = AppSettings.wordSpec.value,
                            titleFont = AppSettings.titleFont.value,
                            smartQuotes = AppSettings.smartQuotes.value,
                            pageNumber = AppSettings.pageNumber.value,
                            signRightChars = AppSettings.signRightChars.value
                        )
                        showEditor = true
                    }) { Icon(Icons.Default.Add, contentDescription = "新增") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BrandTokens.BrandPaper)
            )
        },
        containerColor = BrandTokens.BrandPaper
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp)) {
            Text("保存多套排版格式，Word 页与 AI 助手导出共用当前方案。", fontSize = 11.sp,
                color = Color(0xFF888888), modifier = Modifier.padding(vertical = 8.dp))

            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (profiles.isEmpty()) {
                    item {
                        Column(Modifier.fillMaxWidth().padding(top = 60.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("还没有排版方案", fontSize = 14.sp, color = BrandTokens.BrandInk)
                            Text("点右上角 ＋ 保存当前排版", fontSize = 11.sp, color = Color(0xFFAAAAAA),
                                modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                }
                items(profiles, key = { it.id }) { p ->
                    FormatCard(
                        profile = p,
                        isCurrent = p.id == currentId,
                        onApply = { apply(p) },
                        onEdit = { editing = p; showEditor = true },
                        onDelete = { confirmDelete = p }
                    )
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }

    if (showEditor && editing != null) {
        FormatEditorDialog(
            initial = editing!!,
            onSave = { saved ->
                profiles = WordFormatOps.upsert(profiles, saved)
                persist()
                showEditor = false
                Toast.makeText(context, "已保存「${saved.name}」", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showEditor = false }
        )
    }

    confirmDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("删除方案") },
            text = { Text("确定删除「${p.name}」吗？此操作不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    profiles = WordFormatOps.remove(profiles, p.id)
                    persist()
                    if (currentId == p.id) {
                        AppSettings.clearWordFormat(context)
                        currentId = ""
                    }
                    confirmDelete = null
                }) { Text("删除", color = BrandTokens.BrandRed) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun FormatCard(
    profile: WordFormatProfile,
    isCurrent: Boolean,
    onApply: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(shape = RoundedCornerShape(10.dp), color = if (isCurrent) BrandTokens.BrandParchment else Color(0xFFFBF9F6),
        modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(onClick = onApply)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(profile.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = BrandTokens.BrandInk)
                    if (isCurrent) {
                        Spacer(Modifier.width(6.dp))
                        Surface(shape = RoundedCornerShape(4.dp), color = BrandTokens.BrandRed) {
                            Text("当前", fontSize = 9.sp, color = Color.White, modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp))
                        }
                    }
                }
                Text(profile.summary(), fontSize = 11.sp, color = Color(0xFF8A8A8A), modifier = Modifier.padding(top = 4.dp))
            }
            IconButton(onClick = onApply, modifier = Modifier.size(32.dp)) {
                Icon(if (isCurrent) Icons.Default.Check else Icons.Default.Check, contentDescription = "应用",
                    modifier = Modifier.size(18.dp), tint = if (isCurrent) BrandTokens.BrandRed else Color(0xFFCCCCCC))
            }
            IconButton(onClick = onEdit, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Edit, contentDescription = "编辑", modifier = Modifier.size(16.dp), tint = Color(0xFFAAAAAA))
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Delete, contentDescription = "删除", modifier = Modifier.size(16.dp), tint = Color(0xFFAAAAAA))
            }
        }
    }
}

/** 排版方案编辑弹窗：集中全部参数，保存后成为一个可复用的方案 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FormatEditorDialog(
    initial: WordFormatProfile,
    onSave: (WordFormatProfile) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf(initial.name) }
    var spec by remember { mutableStateOf(initial.spec) }
    var titleFont by remember { mutableStateOf(initial.titleFont) }
    var smartQuotes by remember { mutableStateOf(initial.smartQuotes) }
    var pageNumber by remember { mutableStateOf(initial.pageNumber) }
    var signRightChars by remember { mutableStateOf(initial.signRightChars.toString()) }

    // 数值字段用字符串编辑，保存时 parse
    var titleSize by remember { mutableStateOf(spec.mainTitleSizePt.toString()) }
    var bodySize by remember { mutableStateOf(spec.bodySizePt.toString()) }
    var lineSpacing by remember { mutableStateOf(spec.lineSpacingPt.toString()) }
    var indent by remember { mutableStateOf(spec.indentPt.toString()) }
    var topCm by remember { mutableStateOf(spec.page.topCm.toString()) }
    var bottomCm by remember { mutableStateOf(spec.page.bottomCm.toString()) }
    var leftCm by remember { mutableStateOf(spec.page.leftCm.toString()) }
    var rightCm by remember { mutableStateOf(spec.page.rightCm.toString()) }

    fun d(s: String, fallback: Double): Double = s.toDoubleOrNull() ?: fallback

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id.isBlank()) "新增排版方案" else "编辑排版方案") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("方案名称") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())

                SectionLabel("内置规范（点击下方标签快速载入参数）")
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GovDocSpec.ALL_PRESETS.forEach { preset ->
                        Surface(shape = RoundedCornerShape(6.dp),
                            color = if (spec.specName == preset.specName) BrandTokens.BrandParchment else Color(0xFFF4F4F5),
                            modifier = Modifier.clickable {
                                spec = preset
                                titleSize = preset.mainTitleSizePt.toString()
                                bodySize = preset.bodySizePt.toString()
                                lineSpacing = preset.lineSpacingPt.toString()
                                indent = preset.indentPt.toString()
                                topCm = preset.page.topCm.toString(); bottomCm = preset.page.bottomCm.toString()
                                leftCm = preset.page.leftCm.toString(); rightCm = preset.page.rightCm.toString()
                            }) {
                            Text(preset.specName, fontSize = 11.sp, color = BrandTokens.BrandInk,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                        }
                    }
                }

                SectionLabel("字体与字号")
                NumField("标题字体", titleFont) { titleFont = it }
                NumField("标题字号(pt)", titleSize) { titleSize = it }
                NumField("正文字体", spec.bodyFont) { spec = spec.copy(bodyFont = it) }
                NumField("正文字号(pt)", bodySize) { bodySize = it }
                NumField("二级标题字体", spec.level2TitleFont) { spec = spec.copy(level2TitleFont = it) }
                NumField("二级标题字号(pt)", spec.level2TitleSizePt.toString()) { spec = spec.copy(level2TitleSizePt = d(it, spec.level2TitleSizePt)) }
                NumField("三级标题字体", spec.level3TitleFont) { spec = spec.copy(level3TitleFont = it) }
                NumField("三级标题字号(pt)", spec.level3TitleSizePt.toString()) { spec = spec.copy(level3TitleSizePt = d(it, spec.level3TitleSizePt)) }

                SectionLabel("行距与缩进")
                NumField("固定行距(pt)", lineSpacing) { lineSpacing = it }
                NumField("首行缩进(pt)", indent) { indent = it }

                SectionLabel("页边距(cm)")
                NumField("上", topCm) { topCm = it }
                NumField("下", bottomCm) { bottomCm = it }
                NumField("左", leftCm) { leftCm = it }
                NumField("右", rightCm) { rightCm = it }

                SectionLabel("开关")
                SwitchRow("正文两端对齐", spec.justify) { spec = spec.copy(justify = it) }
                SwitchRow("自动识别主送机关顶格", spec.autoSalutation) { spec = spec.copy(autoSalutation = it) }
                SwitchRow("中文直引号转弯引号", smartQuotes) { smartQuotes = it }
                SwitchRow("添加页码", pageNumber) { pageNumber = it }
                NumField("落款右缩进(字)", signRightChars) { signRightChars = it }

                Spacer(Modifier.height(8.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (name.isBlank()) {
                    Toast.makeText(context, "请填写方案名称", Toast.LENGTH_SHORT).show()
                    return@TextButton
                }
                val finalSpec = spec.copy(
                    mainTitleSizePt = d(titleSize, spec.mainTitleSizePt),
                    bodySizePt = d(bodySize, spec.bodySizePt),
                    lineSpacingPt = d(lineSpacing, spec.lineSpacingPt),
                    indentPt = d(indent, spec.indentPt),
                    page = spec.page.copy(
                        topCm = d(topCm, spec.page.topCm), bottomCm = d(bottomCm, spec.page.bottomCm),
                        leftCm = d(leftCm, spec.page.leftCm), rightCm = d(rightCm, spec.page.rightCm)
                    )
                )
                onSave(initial.copy(
                    name = name.trim(),
                    spec = finalSpec,
                    titleFont = titleFont,
                    smartQuotes = smartQuotes,
                    pageNumber = pageNumber,
                    signRightChars = signRightChars.toIntOrNull()?.coerceIn(0, 8) ?: 4,
                    updatedAt = System.currentTimeMillis()
                ))
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = BrandTokens.BrandBronze,
        modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))
}

@Composable
private fun NumField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label) },
        singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text))
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, color = BrandTokens.BrandInk, modifier = Modifier.weight(1f))
        Surface(shape = RoundedCornerShape(10.dp),
            color = if (checked) BrandTokens.BrandRed else Color(0xFFDDDDDD),
            modifier = Modifier.size(36.dp, 20.dp).clickable { onChange(!checked) }) {
            Box(Modifier.fillMaxSize(), contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart) {
                Surface(shape = RoundedCornerShape(50), color = Color.White, modifier = Modifier.size(16.dp).padding(2.dp)) {}
            }
        }
    }
}
