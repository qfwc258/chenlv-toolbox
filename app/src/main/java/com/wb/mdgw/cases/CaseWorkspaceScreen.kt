package com.wb.mdgw.cases

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wb.mdgw.BrandTokens
import com.wb.mdgw.UI_RADIUS_LG
import com.wb.mdgw.UI_RADIUS_MD
import com.wb.mdgw.UI_SPACE_CARD
import com.wb.mdgw.UI_SPACE_MD
import com.wb.mdgw.ai.AiSettingsStore

/**
 * 案件工作台 · 统一入口。
 *
 * 选一个案件档案 → 看到该案件下 4 类文书，每类两张卡：
 *  - 「手动填表」始终可用，直接进入各模块原有编辑页（一行功能都不删）；
 *  - 「AI 填表」需配置 API Key，无 Key 时置灰并提示，有 Key 时进入模块并自动打开 AI 浮层。
 *
 * 本页只是「壳」，不替代各模块页面；各模块的手动编辑能力、档案带入、草稿管理全部保留。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaseWorkspaceScreen(
    initialCaseId: String = "",
    onBack: () -> Unit,
    onOpenManual: (WorkDocType, CaseProfile?) -> Unit,
    onOpenAi: (WorkDocType, CaseProfile?) -> Unit
) {
    val context = LocalContext.current
    val profiles = remember { CaseProfileStore.load(context) }
    var selectedId by remember { mutableStateOf(initialCaseId) }
    val selected = profiles.firstOrNull { it.id == selectedId }
    var showCasePicker by remember { mutableStateOf(false) }
    val aiReady by remember { mutableStateOf(AiSettingsStore.provider(context).apiKey.isNotBlank()) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("案件工作台", fontSize = 18.sp, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BrandTokens.BrandPaper)
            )
        },
        containerColor = BrandTokens.BrandPaper
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).padding(horizontal = UI_SPACE_MD)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(UI_SPACE_CARD)
        ) {
            // 案件选择卡
            Card(shape = UI_RADIUS_MD, modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().clickable { showCasePicker = true }
                        .padding(UI_SPACE_CARD),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(shape = CircleShape, color = BrandTokens.BrandParchment,
                        modifier = Modifier.size(40.dp)) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Folder, contentDescription = null,
                                tint = BrandTokens.BrandBronze, modifier = Modifier.size(22.dp))
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("当前案件", fontSize = 11.sp, color = BrandTokens.BrandBronze)
                        Text(selected?.displayName ?: "未选择案件（点此选择）",
                            fontSize = 15.sp, fontWeight = FontWeight.Bold,
                            color = if (selected == null) Color(0xFFAAAAAA) else BrandTokens.BrandInk)
                        if (selected != null) {
                            Text(buildString {
                                if (selected.caseNo.isNotBlank()) append("案号 ${selected.caseNo}  ")
                                if (selected.cause.isNotBlank()) append("案由 ${selected.cause}")
                                if (isEmpty()) append(selected.partySummary)
                            }, fontSize = 11.sp, color = Color(0xFF888888))
                        }
                    }
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = "选择案件",
                        tint = BrandTokens.BrandBronze)
                }
            }

            if (selected == null) {
                Card(shape = UI_RADIUS_MD, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(UI_SPACE_CARD),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("先选择一个案件档案", fontSize = 14.sp,
                            fontWeight = FontWeight.Medium, color = BrandTokens.BrandInk)
                        Text("案件档案里的案名、案号、案由和当事人信息，可带入下方各类文书；\n没有档案也可以直接进模块手动填写。",
                            fontSize = 11.sp, color = Color(0xFF888888),
                            modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }

            Text("选择要办理的文书", fontSize = 13.sp, fontWeight = FontWeight.Bold,
                color = BrandTokens.BrandBronze, modifier = Modifier.padding(top = 4.dp))

            WORK_DOCS.forEach { doc ->
                WorkDocCard(
                    doc = doc,
                    profile = selected,
                    aiReady = aiReady,
                    onManual = { onOpenManual(doc.type, selected) },
                    onAi = {
                        if (!aiReady) {
                            Toast.makeText(context, "请先在「AI 法律助手 → 设置」中配置 API Key",
                                Toast.LENGTH_SHORT).show()
                        } else {
                            onOpenAi(doc.type, selected)
                        }
                    }
                )
            }

            Spacer(Modifier.height(16.dp))
            Text("说明：AI 填表是可选加速器，没网或没配 API Key 时仍可用「手动填表」正常办理；各模块的手动编辑、草稿、档案带入功能全部保留。",
                fontSize = 10.sp, color = Color(0xFF999999))
        }
    }

    if (showCasePicker) {
        CasePartyPickerDialog(
            profiles = profiles,
            caseOnly = true,
            onPick = { profile, _ ->
                selectedId = profile.id
                showCasePicker = false
            },
            onDismiss = { showCasePicker = false }
        )
    }
}

/** 工作台支持的 4 类文书 */
enum class WorkDocType { ELEMENT, DOC_GEN, CATALOG, TABLE_FORM }

/** 工作台文书类型 → 证据目录 Hub 的 tab（仅 CATALOG/TABLE_FORM 有效，其余为 0） */
fun WorkDocType.evidenceTab(): Int = if (this == WorkDocType.TABLE_FORM) 2 else 0

private data class WorkDoc(
    val type: WorkDocType,
    val title: String,
    val desc: String,
    val icon: ImageVector
)

private val WORK_DOCS = listOf(
    WorkDoc(WorkDocType.ELEMENT, "要素式文书", "最高法 113 种示范文本，按官方骨架逐项填写",
        Icons.Default.Gavel),
    WorkDoc(WorkDocType.DOC_GEN, "生成文书", "起诉状、代理词等常用文书，字段化生成",
        Icons.Default.Description),
    WorkDoc(WorkDocType.CATALOG, "证据目录", "逐条登记证据，导出规范目录",
        Icons.Default.FactCheck),
    WorkDoc(WorkDocType.TABLE_FORM, "批量表格", "按表格模板批量填入并导出",
        Icons.Default.TableChart)
)

@Composable
private fun WorkDocCard(
    doc: WorkDoc,
    profile: CaseProfile?,
    aiReady: Boolean,
    onManual: () -> Unit,
    onAi: () -> Unit
) {
    Card(shape = UI_RADIUS_MD, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(UI_SPACE_CARD)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = UI_RADIUS_MD, color = BrandTokens.BrandParchment,
                    modifier = Modifier.size(36.dp)) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(doc.icon, contentDescription = null,
                            tint = BrandTokens.BrandBronze, modifier = Modifier.size(20.dp))
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(doc.title, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        color = BrandTokens.BrandInk)
                    Text(doc.desc, fontSize = 10.sp, color = Color(0xFF888888))
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onManual,
                    modifier = Modifier.weight(1f).height(38.dp),
                    shape = UI_RADIUS_MD,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = BrandTokens.BrandRed
                    )
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null,
                        modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("手动填表", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = onAi,
                    modifier = Modifier.weight(1f).height(38.dp),
                    shape = UI_RADIUS_MD,
                    enabled = aiReady,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = if (aiReady) BrandTokens.BrandBronze else Color(0xFFBBBBBB)
                    )
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null,
                        modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (aiReady) "AI 填表" else "AI 未配置", fontSize = 12.sp)
                }
            }
            if (profile == null) {
                Text("未选案件也可进入，进模块后手动填写", fontSize = 10.sp,
                    color = Color(0xFFAAAAAA), modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}
