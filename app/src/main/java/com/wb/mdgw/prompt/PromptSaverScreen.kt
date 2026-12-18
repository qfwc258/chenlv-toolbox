package com.wb.mdgw.prompt

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wb.mdgw.BrandTokens

/**
 * 提示词库：极简清单——一行一条，点整行进入全屏编辑器，右侧图标一键复制。
 * 数据落盘 filesDir/prompts.json，自动纳入 App 备份。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PromptSaverScreen(
    onBack: () -> Unit,
    registerNestedBack: ((() -> Boolean)?) -> Unit = {}
) {
    val context = LocalContext.current
    var items by remember { mutableStateOf(PromptStore.load(context)) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var toast by remember { mutableStateOf("") }

    // 编辑页时系统返回先退编辑，系统返回键与页面返回按钮共用
    val handleBack: () -> Boolean = {
        if (editingId != null) { editingId = null; true } else false
    }
    val currentBack by rememberUpdatedState(handleBack)
    DisposableEffect(registerNestedBack) {
        registerNestedBack { currentBack() }
        onDispose { registerNestedBack(null) }
    }

    LaunchedEffect(toast) {
        if (toast.isNotBlank()) {
            Toast.makeText(context, toast, Toast.LENGTH_SHORT).show()
            toast = ""
        }
    }

    fun copy(text: String) {
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("提示词", text))
            toast = "已复制（${text.length} 字）"
        }.getOrElse { toast = "复制失败：${it.message ?: "未知错误"}" }
    }

    fun openNew() {
        val fresh = SavedPrompt(id = PromptOps.newId())
        items = PromptOps.upsert(items, fresh)
        PromptStore.save(context, items)
        editingId = fresh.id
    }

    // 全屏编辑器：新增或编辑某条
    editingId?.let { id ->
        val target = items.firstOrNull { it.id == id }
        if (target != null) {
            PromptEditorScreen(
                initial = target,
                onSave = { title, content ->
                    val next = target.copy(title = title.trim(), content = content)
                    items = PromptStore.upsert(context, next)
                },
                onDelete = {
                    items = PromptStore.remove(context, id)
                    editingId = null
                    toast = "已删除"
                },
                onBack = { editingId = null }
            )
            return
        }
    }

    Scaffold(
        containerColor = BrandTokens.BrandPaper,
        topBar = {
            TopAppBar(
                title = {
                    Text("提示词库", style = BrandTokens.BrandTopBarTitleStyle.copy(fontSize = BrandTokens.TYPE_TITLE_SP.sp))
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { openNew() }) {
                        Icon(Icons.Default.Add, contentDescription = "新增", tint = BrandTokens.BrandRed)
                    }
                },
                colors = BrandTokens.BrandTopAppBarColors
            )
        }
    ) { pad ->
        if (items.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(pad).padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("还没有保存的提示词", fontSize = 15.sp, color = BrandTokens.BrandInk)
                Spacer(Modifier.height(8.dp))
                Text("点右上角 + 添加第一条", fontSize = 12.sp, color = Color(0xFF888888))
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = { openNew() },
                    colors = ButtonDefaults.buttonColors(containerColor = BrandTokens.BrandRed)
                ) { Text("新增提示词") }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(pad)) {
                items(items, key = { it.id }) { item ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { editingId = item.id }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            item.title.ifBlank { "未命名" },
                            fontSize = 14.sp, fontWeight = FontWeight.Medium, color = BrandTokens.BrandInk,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { copy(item.content) }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "复制",
                                tint = BrandTokens.BrandRed, modifier = Modifier.size(20.dp))
                        }
                    }
                    HorizontalDivider(color = Color(0xFFEFEBE5), thickness = 0.5.dp)
                }
            }
        }
    }
}
