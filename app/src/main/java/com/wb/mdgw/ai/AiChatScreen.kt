package com.wb.mdgw.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wb.mdgw.BrandTokens
import com.wb.mdgw.UI_RADIUS_MD
import com.wb.mdgw.calc.SegmentedButton2
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * AI 法律对话：6 个法律专家 + 多服务商 + 流式问答 + 防幻觉护栏。
 * 移植参照源码 qwertyzhu/cn-lawyer-ai-toolbox 的 AiHubTab 核心交互。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiChatScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var provider by remember { mutableStateOf(AiSettingsStore.provider(context)) }
    var specialistId by remember { mutableStateOf(AiSettingsStore.specialistId(context)) }
    var slot by remember { mutableStateOf(AiSettingsStore.slot(context)) }
    var scenario by remember { mutableStateOf(AiSettingsStore.scenario(context)) }
    var turns by remember { mutableStateOf(AiSettingsStore.history(context)) }
    var input by remember { mutableStateOf("") }
    var pendingImages by remember { mutableStateOf<List<AiImageAttachment>>(emptyList()) }
    var streaming by remember { mutableStateOf(false) }
    var streamContent by remember { mutableStateOf("") }
    var streamReasoning by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var showConfig by remember { mutableStateOf(false) }
    var showDisclaimer by remember { mutableStateOf(!AiSettingsStore.disclaimerSeen(context)) }
    var expandedReasoning by remember { mutableStateOf<Int?>(null) }

    val specialist = AiPresets.specialist(specialistId)
    val client = remember { AiClient() }
    val listState = rememberLazyListState()

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    if (bytes == null) throw IllegalStateException("读取图片失败")
                    val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
                    val base64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                    val att = AiImageAttachment(
                        id = UUID.randomUUID().toString(),
                        name = "截图-${pendingImages.size + 1}",
                        dataUrl = "data:$mime;base64,$base64",
                        mimeType = mime,
                        sizeKb = bytes.size / 1024
                    )
                    pendingImages = pendingImages + att
                }.onFailure { Toast.makeText(context, "图片读取失败：${it.message}", Toast.LENGTH_SHORT).show() }
            }
        }
    }

    // 自动滚动到底部
    LaunchedEffect(turns.size, streamContent.length, streamReasoning.length) {
        if (turns.isNotEmpty() || streaming) {
            runCatching { listState.animateScrollToItem(listState.layoutInfo.totalItemsCount - 1) }
        }
    }

    fun persist() = AiSettingsStore.saveHistory(context, turns)

    fun send() {
        val text = input.trim()
        if ((text.isEmpty() && pendingImages.isEmpty()) || streaming) return
        if (provider.apiKey.isBlank()) {
            errorMsg = "请先在「配置」中填入 API Key（密钥只保存在本机）"
            showConfig = true
            return
        }

        errorMsg = null
        val imageMarks = pendingImages.joinToString("") { "[图片:${it.name}]${it.dataUrl}[/图片]" }
        val userContent = text + if (imageMarks.isEmpty()) "" else "\n$imageMarks"
        val userTurn = ChatTurn("user", userContent, timestamp = System.currentTimeMillis())
        val baseTurns = turns + userTurn
        turns = baseTurns
        input = ""
        pendingImages = emptyList()
        persist()

        streaming = true
        streamContent = ""
        streamReasoning = ""
        client.reset()

        scope.launch {
            val systemTurn = ChatTurn("system", buildSystemPrompt(specialist, scenario))
            try {
                val result = client.stream(provider, slot, baseTurns.map { it.copy(role = "user") }
                    .let { listOf(systemTurn) + it }) { delta ->
                    streamContent += delta.content
                    streamReasoning += delta.reasoning
                }
                val assistantTurn = ChatTurn(
                    "assistant", result.content.ifBlank { "（模型未返回内容）" },
                    reasoning = result.reasoning, usedModel = result.usedModel,
                    timestamp = System.currentTimeMillis()
                )
                turns = turns + assistantTurn
                persist()
            } catch (e: Exception) {
                errorMsg = when (e) {
                    is InterruptedException -> "已停止生成"
                    else -> "请求失败：${e.message ?: "未知错误"}"
                }
                if (streamContent.isNotBlank()) {
                    turns = turns + ChatTurn("assistant", streamContent + "\n\n【生成中断】", timestamp = System.currentTimeMillis())
                    persist()
                }
            } finally {
                streaming = false
                streamContent = ""
                streamReasoning = ""
            }
        }
    }

    fun copyText(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("AI 回复", text))
        Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("AI 法律助手", style = BrandTokens.BrandTopBarTitleStyle.copy(fontSize = 18.sp))
                        Text("${specialist.code} ${specialist.shortTitle} · ${provider.name}",
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        if (turns.isNotEmpty()) {
                            AiSettingsStore.clearHistory(context)
                            turns = emptyList()
                            Toast.makeText(context, "对话已清空", Toast.LENGTH_SHORT).show()
                        }
                    }) { Icon(Icons.Default.DeleteSweep, contentDescription = "清空对话") }
                    IconButton(onClick = { showConfig = true }) { Icon(Icons.Default.Settings, contentDescription = "配置") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BrandTokens.BrandPaper)
            )
        }
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).background(MaterialTheme.colorScheme.background)) {
            // 免责声明条
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFFFDF6E8)),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                shape = UI_RADIUS_MD
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("⚠", fontSize = 14.sp)
                    Spacer(Modifier.width(6.dp))
                    Text("AI 生成内容须经承办律师核对法条原文", fontSize = 11.sp,
                        color = Color(0xFF8A6D3B), modifier = Modifier.weight(1f))
                    Text("说明", fontSize = 11.sp, color = BrandTokens.BrandRed,
                        modifier = Modifier.clickable { showDisclaimer = true })
                }
            }

            // 专家 chips
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AiPresets.SPECIALISTS.forEach { s ->
                    FilterChip(
                        selected = s.id == specialistId,
                        onClick = {
                            specialistId = s.id
                            AiSettingsStore.saveSpecialistId(context, s.id)
                            slot = s.recommendedSlot
                            AiSettingsStore.saveSlot(context, s.recommendedSlot)
                            scenario = ""
                            AiSettingsStore.saveScenario(context, "")
                        },
                        label = { Text(s.shortTitle, fontSize = 11.sp) }
                    )
                }
            }

            // 场景预设 + 模型槽位
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                var showScenario by remember { mutableStateOf(false) }
                TextButton(onClick = { showScenario = true }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Text(if (scenario.isBlank()) "场景：通用" else "场景：${scenario.take(12)}…", fontSize = 11.sp)
                }
                Spacer(Modifier.weight(1f))
                SegmentedButton2(
                    left = "快速", right = "深度思考", leftSelected = slot == ModelSlot.FAST,
                    onSelect = { isFast ->
                        slot = if (isFast) ModelSlot.FAST else ModelSlot.REASONING
                        AiSettingsStore.saveSlot(context, slot)
                    }
                )
                if (showScenario) {
                    AlertDialog(
                        onDismissRequest = { showScenario = false },
                        title = { Text("选择审查场景", fontSize = 16.sp) },
                        text = {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                specialist.presetOptions.forEach { opt ->
                                    Text(opt.group, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                        color = BrandTokens.BrandBronze, modifier = Modifier.padding(top = 8.dp))
                                    Text(opt.label, fontSize = 13.sp,
                                        modifier = Modifier.fillMaxWidth().clickable {
                                            scenario = opt.value
                                            AiSettingsStore.saveScenario(context, opt.value)
                                            showScenario = false
                                        }.padding(vertical = 8.dp))
                                    HorizontalDivider()
                                }
                                if (specialist.presetOptions.isEmpty()) Text("该专家暂无预设场景", fontSize = 12.sp)
                            }
                        },
                        confirmButton = { TextButton(onClick = {
                            scenario = ""; AiSettingsStore.saveScenario(context, ""); showScenario = false
                        }) { Text("恢复通用") } }
                    )
                }
            }

            if (errorMsg != null) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFFDECEA)),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                    shape = UI_RADIUS_MD
                ) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(errorMsg!!, fontSize = 12.sp, color = Color(0xFFB03A2E), modifier = Modifier.weight(1f))
                        IconButton(onClick = { errorMsg = null }) { Icon(Icons.Default.Close, contentDescription = "关闭") }
                    }
                }
            }

            // 对话列表
            LazyColumn(
                modifier = Modifier.fillMaxSize().weight(1f).padding(horizontal = 12.dp),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (turns.isEmpty() && !streaming) {
                    item {
                        Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.Gavel, contentDescription = null, tint = BrandTokens.BrandBronze, modifier = Modifier.size(40.dp))
                            Spacer(Modifier.height(12.dp))
                            Text(specialist.title, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                                color = BrandTokens.BrandInk, textAlign = TextAlign.Center)
                            Spacer(Modifier.height(8.dp))
                            Text(specialist.desc, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center)
                            Spacer(Modifier.height(16.dp))
                            Text(specialist.badge, fontSize = 11.sp, color = BrandTokens.BrandRed)
                        }
                    }
                }

                itemsIndexed(turns) { idx, turn ->
                    ChatBubble(
                        turn = turn,
                        expandedReasoning = expandedReasoning == idx,
                        onToggleReasoning = { expandedReasoning = if (expandedReasoning == idx) null else idx },
                        onCopy = { copyText(turn.content) }
                    )
                }

                if (streaming) {
                    item {
                        StreamingBubble(
                            content = streamContent,
                            reasoning = streamReasoning,
                            expanded = expandedReasoning == -1,
                            onToggleReasoning = { expandedReasoning = if (expandedReasoning == -1) null else -1 }
                        )
                    }
                }
                item { Spacer(Modifier.height(8.dp)) }
            }

            // 输入区
            Column(Modifier.fillMaxWidth().background(BrandTokens.BrandPaper).padding(8.dp)) {
                if (pendingImages.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pendingImages.forEach { img ->
                            InputChip(
                                selected = true,
                                onClick = { pendingImages = pendingImages - img },
                                label = { Text("${img.name} ${img.sizeKb}KB", fontSize = 10.sp) },
                                trailingIcon = { Icon(Icons.Default.Close, contentDescription = "移除", modifier = Modifier.size(14.dp)) }
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.Bottom) {
                    IconButton(onClick = { imagePicker.launch("image/*") }, enabled = !streaming) {
                        Icon(Icons.Default.Image, contentDescription = "添加截图")
                    }
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text(specialist.placeholder.take(40), fontSize = 12.sp) },
                        maxLines = 5,
                        enabled = !streaming,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                        shape = UI_RADIUS_MD
                    )
                    if (streaming) {
                        FilledTonalIconButton(onClick = { client.cancel(); errorMsg = "已停止生成" }) {
                            Icon(Icons.Default.Stop, contentDescription = "停止")
                        }
                    } else {
                        FilledIconButton(onClick = { send() }, enabled = input.isNotBlank() || pendingImages.isNotEmpty()) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送")
                        }
                    }
                }
                Text("⚠ $AI_LEGAL_DISCLAIMER", fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }

    if (showConfig) {
        ConfigSheet(
            provider = provider,
            onDismiss = { showConfig = false },
            onSave = { updated ->
                provider = updated
                AiSettingsStore.saveProvider(context, updated)
                showConfig = false
                Toast.makeText(context, "配置已保存", Toast.LENGTH_SHORT).show()
            },
            onTest = { updated ->
                val result = AiClient().runCatching { testConnection(updated) }
                result.getOrElse { "测试失败：${it.message}" }
            }
        )
    }

    if (showDisclaimer) {
        AlertDialog(
            onDismissRequest = { showDisclaimer = false; AiSettingsStore.markDisclaimerSeen(context) },
            title = { Text("使用须知", fontSize = 17.sp) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("1. $AI_LEGAL_DISCLAIMER", fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("2. API Key 仅保存在本机 SharedPreferences，不上传、不随 APK 分发。请自行向服务商申请并充值。", fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("3. 本模块仅提供执业辅助，不替代承办律师的专业判断。涉及法条援引请点开「法律查询」核对原文。", fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("4. 对话历史保存在本机，最多保留最近 60 轮。请勿输入未脱敏的当事人敏感信息。", fontSize = 13.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { showDisclaimer = false; AiSettingsStore.markDisclaimerSeen(context) }) { Text("我已了解") }
            }
        )
    }
}

/** 构建 system prompt：专家提示词 + 场景预设 */
private fun buildSystemPrompt(specialist: AiSpecialist, scenario: String): String {
    return if (scenario.isBlank()) specialist.systemPrompt
    else "${specialist.systemPrompt}\n\n【本次任务的补充立场/场景】\n$scenario"
}

@Composable
private fun ChatBubble(
    turn: ChatTurn,
    expandedReasoning: Boolean,
    onToggleReasoning: () -> Unit,
    onCopy: () -> Unit
) {
    val isUser = turn.isUser()
    val bubbleColor by animateColorAsState(
        if (isUser) Color(0xFFF1ECE0) else BrandTokens.BrandPaper
    )
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (isUser) Alignment.End else Alignment.Start) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (isUser) "我" else "AI · ${turn.usedModel.take(18)}", fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!isUser) {
                IconButton(onClick = onCopy, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "复制", modifier = Modifier.size(13.dp))
                }
            }
        }
        Surface(color = bubbleColor, shape = UI_RADIUS_MD,
            modifier = Modifier.fillMaxWidth(0.9f)) {
            Column(Modifier.padding(12.dp)) {
                if (turn.reasoning.isNotBlank()) {
                    Row(modifier = Modifier.clickable(onClick = onToggleReasoning), verticalAlignment = Alignment.CenterVertically) {
                        Text("💭 思考过程", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = BrandTokens.BrandBronze)
                        Icon(if (expandedReasoning) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    if (expandedReasoning) {
                        Text(turn.reasoning, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp))
                    }
                }
                Text(turn.content, fontSize = 14.sp, color = BrandTokens.BrandInk,
                    lineHeight = 22.sp)
            }
        }
    }
}

@Composable
private fun StreamingBubble(content: String, reasoning: String, expanded: Boolean, onToggleReasoning: () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.Start) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("AI · 生成中…", fontSize = 10.sp, color = BrandTokens.BrandRed)
            Spacer(Modifier.width(6.dp))
            CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp)
        }
        Surface(color = BrandTokens.BrandPaper, shape = UI_RADIUS_MD, modifier = Modifier.fillMaxWidth(0.9f)) {
            Column(Modifier.padding(12.dp)) {
                if (reasoning.isNotBlank()) {
                    Row(modifier = Modifier.clickable(onClick = onToggleReasoning), verticalAlignment = Alignment.CenterVertically) {
                        Text("💭 思考过程（${reasoning.length} 字）", fontSize = 11.sp, color = BrandTokens.BrandBronze)
                        Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    if (expanded) Text(reasoning, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (content.isNotBlank()) {
                    Text(content, fontSize = 14.sp, color = BrandTokens.BrandInk, lineHeight = 22.sp)
                } else if (reasoning.isBlank()) {
                    Text("正在连接模型…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConfigSheet(
    provider: AiProviderConfig,
    onDismiss: () -> Unit,
    onSave: (AiProviderConfig) -> Unit,
    onTest: suspend (AiProviderConfig) -> String
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf(provider) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var showModels by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var modelLoading by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("AI 服务配置", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("API Key 仅存本机，请自行向服务商申请。", fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)

            // 服务商预设
            Text("服务商预设", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = BrandTokens.BrandBronze)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AiPresets.PROVIDERS.forEach { p ->
                    FilterChip(
                        selected = draft.presetId == p.id,
                        onClick = { draft = AiPresets.configFromPreset(p).copy(apiKey = draft.apiKey); testResult = null },
                        label = { Text(p.shortName(), fontSize = 11.sp) }
                    )
                }
            }
            val preset = AiPresets.preset(draft.presetId)
            Text(preset.guide, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

            OutlinedTextField(
                value = draft.baseUrl, onValueChange = { draft = draft.copy(baseUrl = it) },
                label = { Text("Base URL") }, modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            OutlinedTextField(
                value = draft.apiKey, onValueChange = { draft = draft.copy(apiKey = it) },
                label = { Text("API Key") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
            )
            OutlinedTextField(
                value = draft.fastModel, onValueChange = { draft = draft.copy(fastModel = it) },
                label = { Text("快速模型") }, modifier = Modifier.fillMaxWidth(), singleLine = true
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
                            models = AiClient().fetchModels(draft)
                            showModels = true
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

            if (testResult != null) {
                Text(testResult!!, fontSize = 12.sp,
                    color = if (testResult!!.contains("失败")) Color(0xFFB03A2E) else BrandTokens.BrandBronze)
            }

            if (showModels && models.isNotEmpty()) {
                Text("可用模型（点击填入快速模型）", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Column(Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState())) {
                    models.forEach { m ->
                        Text(m, fontSize = 12.sp, modifier = Modifier.fillMaxWidth()
                            .clickable { draft = draft.copy(fastModel = m) }.padding(vertical = 6.dp))
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 24.dp)) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                Button(onClick = { onSave(draft) }, modifier = Modifier.weight(1f)) { Text("保存") }
            }
        }
    }
}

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
