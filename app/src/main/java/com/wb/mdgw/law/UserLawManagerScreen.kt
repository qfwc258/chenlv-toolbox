package com.wb.mdgw.law

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wb.mdgw.BrandTokens
import com.wb.mdgw.UI_RADIUS_MD
import com.wb.mdgw.UI_SPACE_CARD

private fun cnArticleLabel(no: Int): String = LawFullTextParser.cnArticleLabel(no)

/**
 * 法规管理：新增/编辑/删除用户自建法律，隐藏与恢复内置法律。
 *
 * 内置语料只读，本页只写 filesDir/user_laws.json；[onChanged] 通知上层刷新检索索引。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserLawManagerScreen(onBack: () -> Unit, onChanged: () -> Unit) {
    val context = LocalContext.current
    var data by remember { mutableStateOf(UserLawStore.load(context)) }
    var editing by remember { mutableStateOf<NationalLaw?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<NationalLaw?>(null) }
    var toast by remember { mutableStateOf("") }

    val builtin = remember {
        NationalLawStore.parse(NationalLawStore.readRaw(context) ?: "")?.laws ?: emptyList()
    }
    val hiddenBuiltin = remember(builtin, data.hiddenLawIds) {
        builtin.filter { UserLawMerge.lawKey(it) in data.hiddenLawIds }
    }

    fun commit(next: UserLawData) {
        UserLawStore.save(context, next)
        data = next
        onChanged()
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val raw = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }.getOrNull()
        if (raw == null) {
            toast = "读取文件失败"
            return@rememberLauncherForActivityResult
        }
        val laws = UserLawImport.parse(raw).filter { it.lawName.isNotBlank() }
        if (laws.isEmpty()) {
            toast = "未识别到法律数据，请检查 JSON 格式"
            return@rememberLauncherForActivityResult
        }
        val merged = data.laws.associateBy { it.lawName }.toMutableMap()
        laws.forEach { merged[it.lawName] = it }
        commit(data.copy(laws = merged.values.toList()))
        toast = "已导入 ${laws.size} 部法律"
    }

    LaunchedEffect(toast) {
        if (toast.isNotBlank()) {
            Toast.makeText(context, toast, Toast.LENGTH_SHORT).show()
            toast = ""
        }
    }

    Scaffold(
        containerColor = BrandTokens.BrandPaper,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "法规管理",
                        style = BrandTokens.BrandTopBarTitleStyle.copy(fontSize = BrandTokens.TYPE_TITLE_SP.sp)
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BrandTokens.BrandPaper)
            )
        }
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(12.dp)
        ) {
            Text(
                "自建法规参与检索、目录、全文阅读和引用核验；内置法规只读，隐藏后可随时恢复。",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.outline
            )
            Spacer(Modifier.height(10.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { editing = null; showEditor = true },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("新增法律", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    modifier = Modifier.weight(1f)
                ) { Text("JSON 导入", fontSize = 12.sp) }
            }
            Spacer(Modifier.height(12.dp))

            Text("我的法规（${data.laws.size}）", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            if (data.laws.isEmpty()) {
                Text("暂无自建法规", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(top = 6.dp))
            } else {
                data.laws.forEach { law ->
                    Column(
                        Modifier.fillMaxWidth().padding(top = 6.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f), UI_RADIUS_MD)
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                law.lawName, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { editing = law; showEditor = true }) {
                                Text("编辑", fontSize = 11.sp)
                            }
                            TextButton(onClick = { confirmDelete = law }) {
                                Text("删除", fontSize = 11.sp, color = BrandTokens.BrandRed)
                            }
                        }
                        Text("${law.articles.size} 条 · ${law.lawDepartment.ifBlank { "未分类" }}",
                            fontSize = 10.sp, color = MaterialTheme.colorScheme.outline)
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Text("已隐藏的内置法规（${hiddenBuiltin.size}）", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            if (hiddenBuiltin.isEmpty()) {
                Text("无", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(top = 6.dp))
            } else {
                hiddenBuiltin.forEach { law ->
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f), UI_RADIUS_MD)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(law.lawName, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            commit(data.copy(hiddenLawIds = data.hiddenLawIds - UserLawMerge.lawKey(law)))
                            toast = "已恢复 ${law.lawName}"
                        }) { Text("恢复", fontSize = 11.sp) }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showEditor) {
        LawEditorDialog(
            initial = editing,
            onDismiss = { showEditor = false },
            onSave = { law ->
                val next = data.laws.associateBy { it.lawName }.toMutableMap()
                next[law.lawName] = law
                commit(data.copy(laws = next.values.toList()))
                showEditor = false
                toast = "已保存 ${law.lawName}"
            }
        )
    }

    confirmDelete?.let { law ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("删除自建法规") },
            text = { Text("确定删除《${law.lawName}》？内置法规不受影响。") },
            confirmButton = {
                TextButton(onClick = {
                    commit(data.copy(laws = data.laws.filter { it.lawName != law.lawName }))
                    confirmDelete = null
                }) { Text("删除", color = BrandTokens.BrandRed) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("取消") } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LawEditorDialog(
    initial: NationalLaw?,
    onDismiss: () -> Unit,
    onSave: (NationalLaw) -> Unit
) {
    var name by remember { mutableStateOf(initial?.lawName ?: "") }
    var department by remember { mutableStateOf(initial?.lawDepartment ?: "") }
    var effective by remember { mutableStateOf(initial?.effectiveDate ?: "") }
    var articles by remember {
        mutableStateOf(initial?.articles?.ifEmpty { listOf(NationalArticle(1, "第一条", text = "")) }
            ?: listOf(NationalArticle(1, "第一条", text = "")))
    }
    var error by remember { mutableStateOf("") }
    // 全文粘贴模式：一次解析整部法律，解析结果填入逐条列表可继续微调
    var pasteMode by remember { mutableStateOf(false) }
    var fullText by remember { mutableStateOf("") }
    var parsedSummary by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新增法律" else "编辑法律", fontSize = 16.sp) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("法律名称", fontSize = 11.sp) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, shape = UI_RADIUS_MD
                )
                OutlinedTextField(
                    value = department, onValueChange = { department = it },
                    label = { Text("部门（如 民法商法）", fontSize = 11.sp) },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = true, shape = UI_RADIUS_MD
                )
                OutlinedTextField(
                    value = effective, onValueChange = { effective = it },
                    label = { Text("施行日期（YYYY-MM-DD，选填）", fontSize = 11.sp) },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = true, shape = UI_RADIUS_MD
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("条文", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = {
                        pasteMode = !pasteMode
                        parsedSummary = ""
                    }) {
                        Text(if (pasteMode) "逐条录入" else "粘贴全文", fontSize = 11.sp)
                    }
                }

                if (pasteMode) {
                    Text(
                        "整部复制法律文本，自动识别「第一条」等条号与章节；条号需为「第X条」开头。",
                        fontSize = 10.sp, color = MaterialTheme.colorScheme.outline
                    )
                    OutlinedTextField(
                        value = fullText, onValueChange = { fullText = it },
                        label = { Text("粘贴法律全文", fontSize = 11.sp) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 240.dp),
                        shape = UI_RADIUS_MD
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val r = LawFullTextParser.parse(fullText)
                                if (r.articles.isEmpty()) {
                                    error = r.warning.ifBlank { "未识别到条文" }
                                    parsedSummary = ""
                                } else {
                                    articles = r.articles
                                    if (name.isBlank() && r.lawName.isNotBlank()) name = r.lawName
                                    error = ""
                                    parsedSummary = buildString {
                                        append("已解析 ${r.articles.size} 条")
                                        if (r.chapterCount > 0) append(" · ${r.chapterCount} 章")
                                        if (r.lawName.isNotBlank()) append(" · 法名：${r.lawName}")
                                        if (r.warning.isNotBlank()) append("\n⚠ ${r.warning}")
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("解析全文", fontSize = 12.sp) }
                        if (articles.isNotEmpty()) {
                            OutlinedButton(onClick = { pasteMode = false }, modifier = Modifier.weight(1f)) {
                                Text("逐条核对", fontSize = 12.sp)
                            }
                        }
                    }
                    if (parsedSummary.isNotBlank()) {
                        Text(parsedSummary, fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 6.dp))
                    }
                } else {
                articles.forEachIndexed { idx, a ->
                    Column(
                        Modifier.fillMaxWidth().padding(top = 6.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f), UI_RADIUS_MD)
                            .padding(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = a.no.toString(), onValueChange = { v ->
                                    val n = v.filter { it.isDigit() }.toIntOrNull() ?: 0
                                    articles = articles.toMutableList().also { it[idx] = a.copy(no = n) }
                                },
                                label = { Text("条号", fontSize = 10.sp) },
                                modifier = Modifier.weight(0.7f), singleLine = true, shape = UI_RADIUS_MD
                            )
                            Spacer(Modifier.width(6.dp))
                            OutlinedTextField(
                                value = a.label, onValueChange = { v ->
                                    articles = articles.toMutableList().also { it[idx] = a.copy(label = v) }
                                },
                                label = { Text("中文条号", fontSize = 10.sp) },
                                modifier = Modifier.weight(1.3f), singleLine = true, shape = UI_RADIUS_MD
                            )
                            TextButton(onClick = { articles = articles.filterIndexed { i, _ -> i != idx } }) {
                                Text("删", fontSize = 11.sp, color = BrandTokens.BrandRed)
                            }
                        }
                        OutlinedTextField(
                            value = a.chapter, onValueChange = { v ->
                                articles = articles.toMutableList().also { it[idx] = a.copy(chapter = v) }
                            },
                            label = { Text("章名（选填）", fontSize = 10.sp) },
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp), singleLine = true, shape = UI_RADIUS_MD
                        )
                        OutlinedTextField(
                            value = a.text, onValueChange = { v ->
                                articles = articles.toMutableList().also { it[idx] = a.copy(text = v) }
                            },
                            label = { Text("条文正文", fontSize = 10.sp) },
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp), shape = UI_RADIUS_MD
                        )
                    }
                }
                TextButton(onClick = {
                    val nextNo = (articles.maxOfOrNull { it.no } ?: 0) + 1
                    articles = articles + NationalArticle(nextNo, cnArticleLabel(nextNo), text = "")
                }) { Text("＋ 添加条文", fontSize = 12.sp) }
                if (error.isNotBlank()) {
                    Text(error, fontSize = 11.sp, color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 6.dp))
                }
                } // end else (逐条录入)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    name.isBlank() -> error = "请填写法律名称"
                    articles.isEmpty() -> error = "请至少添加一条条文"
                    articles.any { it.no <= 0 } -> error = "条号必须大于 0"
                    else -> onSave(
                        NationalLaw(
                            lawId = initial?.lawId?.ifBlank { "user_${name.hashCode()}" } ?: "user_${name.hashCode()}",
                            lawName = name.trim(),
                            lawDepartment = department.trim(),
                            effectiveDate = effective.trim(),
                            status = "用户自建",
                            articles = articles.map { a ->
                                a.copy(label = a.label.ifBlank { cnArticleLabel(a.no) })
                            }.sortedBy { it.no }
                        )
                    )
                }
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
