package com.wb.mdgw.cases

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wb.mdgw.BrandTokens
import com.wb.mdgw.UI_RADIUS_MD
import com.wb.mdgw.UI_SPACE_CARD

/** 案件档案列表页：一屏管好所有案件当事人，供各文书模块带入。 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun CaseProfileScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var profiles by remember { mutableStateOf(CaseProfileStore.load(context)) }
    var editing by remember { mutableStateOf<CaseProfile?>(null) }
    var confirmDelete by remember { mutableStateOf<CaseProfile?>(null) }

    fun refresh() { profiles = CaseProfileStore.load(context) }

    Scaffold(
        containerColor = BrandTokens.BrandPaper,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("案件档案", style = BrandTokens.BrandTopBarTitleStyle.copy(fontSize = BrandTokens.TYPE_TITLE_SP.sp))
                        Text("当事人信息一次录入，多份文书复用", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", modifier = Modifier.size(20.dp))
                    }
                },
                actions = { Text("${profiles.size} 案", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(end = 12.dp)) },
                colors = BrandTokens.BrandTopAppBarColors
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { editing = CaseProfile.create("") }) {
                Icon(Icons.Default.Add, contentDescription = "新建案件")
            }
        }
    ) { pad ->
        if (profiles.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(pad).padding(UI_SPACE_CARD)) {
                Text("还没有案件档案，点右下角 + 新建", fontSize = 13.sp, color = MaterialTheme.colorScheme.outline)
            }
        } else {
            LazyColumn(Modifier.fillMaxWidth().padding(pad), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(profiles.size) { idx ->
                    val p = profiles[idx]
                    Card(
                        shape = UI_RADIUS_MD,
                        modifier = Modifier.fillMaxWidth().clickable { editing = p }
                    ) {
                        Row(Modifier.padding(UI_SPACE_CARD), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(p.displayName, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val sub = buildList {
                                    if (p.caseNo.isNotBlank()) add("案号 ${p.caseNo}")
                                    if (p.cause.isNotBlank()) add("案由 ${p.cause}")
                                }.joinToString(" · ")
                                if (sub.isNotBlank()) Text(sub, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(p.partySummary, fontSize = 11.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = { confirmDelete = p }) {
                                Icon(Icons.Default.Delete, contentDescription = "删除", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
                item { Spacer(Modifier.size(72.dp)) }
            }
        }
    }

    editing?.let { p ->
        CaseEditorDialog(
            initial = p,
            onDismiss = { editing = null },
            onSave = { saved -> CaseProfileStore.upsert(context, saved); editing = null; refresh() }
        )
    }
    confirmDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("删除案件档案") },
            text = { Text("确定删除「${p.displayName}」？此操作不可撤销。") },
            confirmButton = {
                TextButton(onClick = { CaseProfileStore.remove(context, p.id); confirmDelete = null; refresh() }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("取消") } }
        )
    }
}

/** 案件编辑弹窗：基本信息 + 当事人卡片列表。 */
@Composable
private fun CaseEditorDialog(
    initial: CaseProfile,
    onDismiss: () -> Unit,
    onSave: (CaseProfile) -> Unit
) {
    var draft by remember { mutableStateOf(initial) }
    var editingParty by remember { mutableStateOf<PartyEntry?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id.isBlank()) "新建案件" else "编辑案件") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = draft.name, onValueChange = { draft = draft.copy(name = it) }, label = { Text("案件名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = draft.caseNo, onValueChange = { draft = draft.copy(caseNo = it) }, label = { Text("案号") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = draft.cause, onValueChange = { draft = draft.copy(cause = it) }, label = { Text("案由") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Text("当事人（${draft.parties.size}）", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                draft.parties.forEachIndexed { idx, party ->
                    Card(shape = UI_RADIUS_MD, modifier = Modifier.fillMaxWidth().clickable { editingParty = party }) {
                        Row(Modifier.padding(UI_SPACE_CARD), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(party.displayName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(ROLE_OPTIONS.firstOrNull { it.first == party.roleTag }?.second ?: party.roleTag, fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                            }
                            IconButton(onClick = { draft = draft.copy(parties = draft.parties.filterIndexed { i, _ -> i != idx }) }) {
                                Icon(Icons.Default.Delete, contentDescription = "删除当事人", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
                TextButton(onClick = { editingParty = PartyEntry(roleTag = ROLE_OPTIONS.first().first) }) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(" 添加当事人", fontSize = 12.sp)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(draft.copy(name = draft.name.ifBlank { "未命名案件" })) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )

    editingParty?.let { party ->
        PartyEditorDialog(
            initial = party,
            onDismiss = { editingParty = null },
            onSave = { saved ->
                val exists = draft.parties.any { it.roleTag == party.roleTag && it.data == party.data }
                draft = draft.copy(parties = if (exists) draft.parties.map { if (it == party) saved else it } else draft.parties + saved)
                editingParty = null
            }
        )
    }
}

/** 当事人编辑弹窗：roleTag + 按角色展示的核心字段。 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun PartyEditorDialog(
    initial: PartyEntry,
    onDismiss: () -> Unit,
    onSave: (PartyEntry) -> Unit
) {
    var roleTag by remember { mutableStateOf(initial.roleTag.ifBlank { ROLE_OPTIONS.first().first }) }
    var data by remember { mutableStateOf(initial.data) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑当事人") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("角色", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ROLE_OPTIONS.forEach { (tag, label) ->
                        FilterChip(selected = roleTag == tag, onClick = { roleTag = tag }, label = { Text(label, fontSize = 11.sp) })
                    }
                }
                when {
                    roleTag == "agent" -> {
                        PField("姓名", data.name) { data = data.copy(name = it) }
                        PField("单位 / 律所", data.workUnit) { data = data.copy(workUnit = it) }
                        PField("职务", data.jobTitle) { data = data.copy(jobTitle = it) }
                        PField("联系电话", data.phone) { data = data.copy(phone = it) }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            FilterChip(selected = data.agentAuthority == "一般授权", onClick = { data = data.copy(agentAuthority = "一般授权") }, label = { Text("一般授权", fontSize = 11.sp) })
                            FilterChip(selected = data.agentAuthority == "特别授权", onClick = { data = data.copy(agentAuthority = "特别授权") }, label = { Text("特别授权", fontSize = 11.sp) })
                        }
                    }
                    roleTag.contains("person") -> {
                        PField("姓名", data.name) { data = data.copy(name = it) }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            FilterChip(selected = data.gender == "男", onClick = { data = data.copy(gender = "男") }, label = { Text("男", fontSize = 11.sp) })
                            FilterChip(selected = data.gender == "女", onClick = { data = data.copy(gender = "女") }, label = { Text("女", fontSize = 11.sp) })
                        }
                        PField("证件号码", data.idNumber) { data = data.copy(idNumber = it) }
                        PField("联系电话", data.phone) { data = data.copy(phone = it) }
                        PField("住所地（户籍所在地）", data.domicile) { data = data.copy(domicile = it) }
                        PField("经常居住地", data.residence) { data = data.copy(residence = it) }
                        PField("工作单位", data.workUnit) { data = data.copy(workUnit = it) }
                    }
                    else -> {
                        PField("名称", data.name) { data = data.copy(name = it) }
                        PField("住所地（主要办事机构所在地）", data.domicile) { data = data.copy(domicile = it) }
                        PField("法定代表人 / 负责人", data.legalRep) { data = data.copy(legalRep = it) }
                        PField("联系电话", data.phone) { data = data.copy(phone = it) }
                        PField("统一社会信用代码", data.creditCode) { data = data.copy(creditCode = it) }
                        PField("银行账号", data.bankAccount) { data = data.copy(bankAccount = it) }
                        PField("开户行", data.bankName) { data = data.copy(bankName = it) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(PartyEntry(roleTag = roleTag, data = data)) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun PField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label, fontSize = 12.sp) }, singleLine = true, modifier = Modifier.fillMaxWidth())
}

/**
 * 档案选择弹窗：供要素式文书 / 生成文书带入当事人。
 *
 * @param targetRoleTag 目标行的 roleTag，用于优先列出同族当事人；为空则列全部
 * @param caseOnly      是否允许只带案件级信息（案由/案号），生成文书用
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun CasePartyPickerDialog(
    targetRoleTag: String = "",
    profiles: List<CaseProfile>,
    caseOnly: Boolean = false,
    onPick: (CaseProfile, PartyEntry?) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("从案件档案带入") },
        text = {
            if (profiles.isEmpty()) {
                Text("还没有案件档案，请先到主页「案件档案」新建", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(profiles.size) { idx ->
                        val p = profiles[idx]
                        val matched = if (targetRoleTag.isNotBlank()) p.partiesFor(targetRoleTag) else p.parties
                        Card(shape = UI_RADIUS_MD, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(UI_SPACE_CARD)) {
                                Text(p.displayName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                if (caseOnly) {
                                    TextButton(onClick = { onPick(p, null) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 2.dp)) {
                                        Text("只带入案由 / 案号", fontSize = 11.sp)
                                    }
                                }
                                matched.forEach { party ->
                                    Row(
                                        Modifier.fillMaxWidth().clickable { onPick(p, party) }.padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                                        Spacer(Modifier.size(6.dp))
                                        Text(party.displayName, fontSize = 12.sp)
                                    }
                                }
                                if (matched.isEmpty()) Text("无匹配当事人", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}
