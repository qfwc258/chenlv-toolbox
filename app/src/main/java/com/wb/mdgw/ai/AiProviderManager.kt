package com.wb.mdgw.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wb.mdgw.BrandTokens
import com.wb.mdgw.UI_RADIUS_MD
import com.wb.mdgw.calc.SegmentedButton2
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/**
 * AI 服务商管理页：仿主流 AI 客户端的服务商列表，支持多服务商并存、切换激活、编辑、删除、导入。
 * 入口：聊天页右上齿轮。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiProviderManagerScreen(
    onBack: () -> Unit,
    onProvidersChanged: () -> Unit = {}
) {
    val context = LocalContext.current

    var providers by remember { mutableStateOf(AiSettingsStore.providers(context)) }
    var activeId by remember { mutableStateOf(AiSettingsStore.activeProviderId(context)) }
    var showAddMenu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<AiProviderConfig?>(null) }   // null=不在编辑
    var isNew by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }

    fun refresh() {
        providers = AiSettingsStore.providers(context)
        activeId = AiSettingsStore.activeProviderId(context)
        onProvidersChanged()
    }

    // 按协议分组：OpenAI 兼容 / Anthropic
    val openaiList = providers.filter { it.resolvedProtocol() == AiProtocol.OPENAI }
    val anthropicList = providers.filter { it.resolvedProtocol() == AiProtocol.ANTHROPIC }

    Scaffold(
        containerColor = Color(0xFFFFFFFF),
        topBar = {
            Row(
                Modifier.fillMaxWidth().height(52.dp).background(Color(0xFFFFFFFF)).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                }
                Text("AI 服务商", style = BrandTokens.BrandTopBarTitleStyle.copy(fontSize = BrandTokens.TYPE_TITLE_SP.sp),
                    fontSize = 18.sp, modifier = Modifier.weight(1f))
                IconButton(onClick = { showAddMenu = true }) {
                    Icon(Icons.Default.Add, contentDescription = "添加服务商")
                }
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showAddMenu = true },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("添加", fontSize = 13.sp) },
                containerColor = BrandTokens.BrandRed,
                contentColor = Color.White
            )
        }
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("API Key 仅保存在本机，不上传、不随 APK 分发。点击服务商可编辑，长按可删除。",
                fontSize = 11.sp, color = BrandTokens.BrandBronze)

            if (providers.isEmpty()) {
                Surface(shape = UI_RADIUS_MD, color = Color(0xFFFBF9F6), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("还没有配置服务商", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text("点右上角 + 或底部「添加」按钮，选择预设或导入配置。",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            if (openaiList.isNotEmpty()) {
                Text("OpenAI 兼容", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = BrandTokens.BrandBronze)
                openaiList.forEach { p ->
                    ProviderCard(p, isActive = p.id == activeId,
                        onClick = { editing = p; isNew = false },
                        onLongClick = {
                            val (newList, newActive) = AiSettingsStore.deleteProvider(context, p.id)
                            providers = newList
                            activeId = newActive
                            onProvidersChanged()
                            Toast.makeText(context, "已删除 ${p.name}", Toast.LENGTH_SHORT).show()
                        })
                }
            }
            if (anthropicList.isNotEmpty()) {
                Text("Anthropic Claude", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = BrandTokens.BrandBronze)
                anthropicList.forEach { p ->
                    ProviderCard(p, isActive = p.id == activeId,
                        onClick = { editing = p; isNew = false },
                        onLongClick = {
                            val (newList, newActive) = AiSettingsStore.deleteProvider(context, p.id)
                            providers = newList
                            activeId = newActive
                            onProvidersChanged()
                            Toast.makeText(context, "已删除 ${p.name}", Toast.LENGTH_SHORT).show()
                        })
                }
            }
            Spacer(Modifier.height(70.dp))
        }
    }

    // 添加菜单：添加 AI 服务商 / Import Provider
    if (showAddMenu) {
        ModalBottomSheet(onDismissRequest = { showAddMenu = false }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                ListItem(
                    headlineContent = { Text("添加 AI 服务商") },
                    leadingContent = { Icon(Icons.Default.Add, contentDescription = null) },
                    modifier = Modifier.clickable {
                        showAddMenu = false
                        editing = AiProviderConfig(id = "p-${System.currentTimeMillis()}")
                        isNew = true
                    }
                )
                HorizontalDivider()
                ListItem(
                    headlineContent = { Text("Import Provider") },
                    leadingContent = { Icon(Icons.Default.FileDownload, contentDescription = null) },
                    modifier = Modifier.clickable {
                        showAddMenu = false
                        showImportDialog = true
                    }
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    // 导入 JSON 对话框
    if (showImportDialog) {
        ImportProviderDialog(
            onDismiss = { showImportDialog = false },
            onImport = { configs ->
                val list = providers.toMutableList()
                configs.forEach { c ->
                    // 重新分配 id，避免与现有冲突
                    val safe = c.copy(id = "p-${System.currentTimeMillis()}-${list.size}")
                    list.add(safe)
                }
                AiSettingsStore.saveProviders(context, list)
                if (activeId.isBlank() && list.isNotEmpty()) AiSettingsStore.setActiveProvider(context, list.first().id)
                refresh()
                showImportDialog = false
                Toast.makeText(context, "已导入 ${configs.size} 个服务商", Toast.LENGTH_SHORT).show()
            }
        )
    }

    // 配置表单：新增或编辑
    editing?.let { cfg ->
        ConfigSheet(
            provider = cfg,
            isNew = isNew,
            isActive = cfg.id == activeId,
            onDismiss = { editing = null },
            onSave = { updated ->
                AiSettingsStore.upsertProvider(context, updated)
                editing = null
                refresh()
                Toast.makeText(context, "配置已保存", Toast.LENGTH_SHORT).show()
            },
            onSetActive = {
                AiSettingsStore.setActiveProvider(context, cfg.id)
                editing = null
                refresh()
                Toast.makeText(context, "已切换为 ${cfg.name}", Toast.LENGTH_SHORT).show()
            },
            onDelete = if (isNew) null else {
                {
                    val (newList, newActive) = AiSettingsStore.deleteProvider(context, cfg.id)
                    providers = newList
                    activeId = newActive
                    editing = null
                    onProvidersChanged()
                    Toast.makeText(context, "已删除 ${cfg.name}", Toast.LENGTH_SHORT).show()
                }
            },
            onTest = { updated -> AiClient().runCatching { testConnection(updated) }
                .getOrElse { "测试失败：${it.message}" } }
        )
    }
}

/** 服务商卡片：状态点 + 名称 + 脱敏 Key + 模型数 + 右箭头 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProviderCard(
    p: AiProviderConfig,
    isActive: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    Surface(
        shape = UI_RADIUS_MD,
        color = if (isActive) BrandTokens.BrandParchment.copy(alpha = 0.5f) else Color(0xFFFBF9F6),
        modifier = Modifier.fillMaxWidth().combinedClickable(
            onClick = onClick,
            onLongClick = onLongClick
        )
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            // 状态点：有 Key = 绿，无 Key = 灰
            Box(
                Modifier.size(9.dp).background(
                    if (p.apiKey.isNotBlank()) Color(0xFF4CAF50) else Color(0xFFBDBDBD), CircleShape
                )
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(p.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        color = BrandTokens.BrandInk)
                    if (isActive) {
                        Spacer(Modifier.width(6.dp))
                        Surface(color = BrandTokens.BrandRed, shape = CircleShape) {
                            Text("使用中", fontSize = 9.sp, color = Color.White,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                        }
                    }
                }
                Spacer(Modifier.height(3.dp))
                val keyLine = if (p.apiKey.isBlank()) "未填写 API Key" else "API Key · ${p.maskedKey()}"
                Text(keyLine, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val count = if (p.models.isNotEmpty()) p.models.size else p.filledModelCount()
                Text("$count 个模型", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Default.KeyboardArrowRight, contentDescription = null,
                modifier = Modifier.size(20.dp), tint = Color(0xFF999999))
        }
    }
}

/** Import Provider 对话框：从剪贴板读取 JSON（单个对象或数组） */
@Composable
private fun ImportProviderDialog(
    onDismiss: () -> Unit,
    onImport: (List<AiProviderConfig>) -> Unit
) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val json = remember { Json { ignoreUnknownKeys = true } }

    fun doImport() {
        error = null
        runCatching {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) throw IllegalArgumentException("内容为空")
            val configs = if (trimmed.startsWith("[")) {
                json.decodeFromString<List<AiProviderConfig>>(trimmed)
            } else {
                listOf(json.decodeFromString<AiProviderConfig>(trimmed))
            }
            if (configs.isEmpty()) throw IllegalArgumentException("没有可导入的服务商")
            onImport(configs)
        }.onFailure { error = "导入失败：${it.message}" }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import Provider", fontSize = 18.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text("粘贴服务商配置 JSON（单个对象或数组），密钥仅存本机。", fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = text, onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 260.dp),
                    label = { Text("配置 JSON") },
                    placeholder = { Text("{ \"name\": \"我的服务\", \"baseUrl\": \"...\", \"apiKey\": \"...\" }") }
                )
                IconButton(onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.primaryClip?.getItemAt(0)?.text?.toString()?.let { text = it.trim() }
                        ?: Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show()
                }) { Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp)); Text("从剪贴板粘贴", fontSize = 12.sp)
                } }
                if (error != null) Text(error!!, fontSize = 11.sp, color = BrandTokens.BrandRed)
            }
        },
        confirmButton = { TextButton(onClick = { doImport() }) { Text("导入") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

/** 增强版配置表单：新增/编辑/删除/设为使用 + UI 优化 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ConfigSheet(
    provider: AiProviderConfig,
    isNew: Boolean,
    isActive: Boolean,
    onDismiss: () -> Unit,
    onSave: (AiProviderConfig) -> Unit,
    onSetActive: () -> Unit,
    onDelete: (() -> Unit)?,
    onTest: suspend (AiProviderConfig) -> String
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf(provider.copy(models = provider.models)) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var modelLoading by remember { mutableStateOf(false) }
    var showKey by remember { mutableStateOf(false) }
    var selectedModelSlot by remember { mutableStateOf(0) } // 拉取模型点击填入哪个槽：0快速 1深度 2视觉

    fun pasteKey(): String {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        return cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim() ?: ""
    }

    fun copyKey() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("API Key", draft.apiKey))
        Toast.makeText(context, "API Key 已复制", Toast.LENGTH_SHORT).show()
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(if (isNew) "添加 AI 服务商" else "编辑服务商", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("API Key 仅存本机，请自行向服务商申请；可直接粘贴 Token。", fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)

            // 顶部状态卡
            Surface(shape = UI_RADIUS_MD, color = Color(0xFFFBF9F6), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).background(
                        if (draft.apiKey.isNotBlank()) Color(0xFF4CAF50) else Color(0xFFBDBDBD), CircleShape))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (draft.name.isBlank()) "未命名服务商" else draft.name,
                            fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(if (draft.models.isNotEmpty()) "${draft.models.size} 个可用模型"
                            else "${draft.filledModelCount()} 个模型槽已填",
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (isActive) Text("使用中", fontSize = 10.sp, color = BrandTokens.BrandRed)
                }
            }

            Text("服务商预设", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = BrandTokens.BrandBronze)
            // FlowRow：自动换行，全部预设可见
            androidx.compose.foundation.layout.FlowRow(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AiPresets.PROVIDERS.forEach { p ->
                    FilterChip(
                        selected = draft.presetId == p.id,
                        onClick = {
                            draft = AiPresets.configFromPreset(p).copy(
                                id = draft.id, apiKey = draft.apiKey, models = draft.models
                            )
                            testResult = null
                        },
                        label = { Text(p.shortName(), fontSize = 11.sp) }
                    )
                }
            }
            val preset = AiPresets.preset(draft.presetId)
            Text(preset.guide, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

            OutlinedTextField(
                value = draft.name, onValueChange = { draft = draft.copy(name = it) },
                label = { Text("名称") }, modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            OutlinedTextField(
                value = draft.baseUrl, onValueChange = { draft = draft.copy(baseUrl = it) },
                label = { Text("Base URL") }, modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            OutlinedTextField(
                value = draft.apiKey,
                onValueChange = { draft = draft.copy(apiKey = it.trim()) },
                label = { Text("API Key / Token") },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    Row {
                        IconButton(onClick = {
                            val v = pasteKey()
                            if (v.isNotBlank()) { draft = draft.copy(apiKey = v); Toast.makeText(context, "已粘贴", Toast.LENGTH_SHORT).show() }
                            else Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show()
                        }) { Text("贴", fontSize = 12.sp, color = BrandTokens.BrandRed) }
                        IconButton(onClick = { copyKey() }) { Icon(Icons.Default.ContentCopy, contentDescription = "复制") }
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(if (showKey) Icons.Default.VisibilityOff else Icons.Default.Visibility, contentDescription = "显示或隐藏")
                        }
                    }
                }
            )
            Text("若输入法安全键盘无法粘贴，请点「贴」直接读取剪贴板。", fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)

            Text("模型", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = BrandTokens.BrandBronze)
            OutlinedTextField(
                value = draft.fastModel, onValueChange = { draft = draft.copy(fastModel = it) },
                label = { Text("快速模型") }, placeholder = { Text(preset.fastModel) },
                modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            OutlinedTextField(
                value = draft.reasoningModel, onValueChange = { draft = draft.copy(reasoningModel = it) },
                label = { Text("深度思考模型") }, modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            OutlinedTextField(
                value = draft.visionModel, onValueChange = { draft = draft.copy(visionModel = it) },
                label = { Text("视觉模型（可选，用于截图识图）") }, modifier = Modifier.fillMaxWidth(), singleLine = true
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    scope.launch {
                        modelLoading = true
                        try {
                            val fetched = AiClient().fetchModels(draft)
                            draft = draft.copy(models = fetched)
                            testResult = "已拉取 ${fetched.size} 个模型"
                        } catch (e: Exception) {
                            testResult = "拉取模型失败：${e.message}"
                        } finally { modelLoading = false }
                    }
                }, enabled = !modelLoading) { Text(if (modelLoading) "拉取中…" else "拉取模型列表") }

                TextButton(onClick = {
                    scope.launch {
                        testing = true; testResult = "测试中…"
                        testResult = onTest(draft)
                        testing = false
                    }
                }, enabled = !testing) { Text(if (testing) "测试中…" else "测试连通") }
            }

            // 拉取到的模型：点选填入槽位（0快速 1深度 2视觉）
            if (draft.models.isNotEmpty()) {
                Text("可用模型（点击填入所选槽位：快速 / 深度 / 视觉）", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("快速", "深度", "视觉").forEachIndexed { i, label ->
                        FilterChip(selected = selectedModelSlot == i, onClick = { selectedModelSlot = i },
                            label = { Text(label, fontSize = 11.sp) })
                    }
                }
                Column(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
                    draft.models.forEach { m ->
                        Text(m, fontSize = 12.sp, modifier = Modifier.fillMaxWidth()
                            .clickable {
                                draft = when (selectedModelSlot) {
                                    1 -> draft.copy(reasoningModel = m)
                                    2 -> draft.copy(visionModel = m)
                                    else -> draft.copy(fastModel = m)
                                }
                            }.padding(vertical = 6.dp))
                    }
                }
            }

            if (testResult != null) {
                Text(testResult!!, fontSize = 12.sp,
                    color = if (testResult!!.contains("失败")) BrandTokens.BrandRed else BrandTokens.BrandBronze)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 24.dp)) {
                if (!isNew && onDelete != null) {
                    OutlinedButton(onClick = { onDelete.invoke() }, modifier = Modifier.weight(1f)) {
                        Text("删除", color = BrandTokens.BrandRed)
                    }
                    if (!isActive) {
                        OutlinedButton(onClick = onSetActive, modifier = Modifier.weight(1f)) { Text("设为使用") }
                    }
                }
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                Button(onClick = { onSave(draft) }, modifier = Modifier.weight(1f)) { Text("保存") }
            }
        }
    }
}

/** 把 ProviderPreset 的短名映射集中在这里（原 AiChatScreen.kt 中的扩展已迁移） */
private fun ProviderPreset.shortName(): String = when (id) {
    "deepseek" -> "DeepSeek"
    "siliconflow" -> "硅基流动"
    "aliyun-bailian" -> "阿里百炼"
    "moonshot-kimi" -> "Kimi"
    "zhipu-glm" -> "智谱GLM"
    "volcengine-ark" -> "火山方舟"
    "custom-openai" -> "自定义OpenAI"
    "custom-anthropic" -> "自定义Claude"
    else -> name
}
