package com.wb.mdgw.prompt

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wb.mdgw.BrandTokens
import com.wb.mdgw.UI_RADIUS_MD
import com.wb.mdgw.UI_SPACE_CARD
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 提示词库：保存常用提示词，一键复制，可新增/编辑/删除。
 * 数据落盘 filesDir/prompts.json，自动纳入 App 备份。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PromptSaverScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var items by remember { mutableStateOf(PromptStore.load(context)) }
    var editing by remember { mutableStateOf<SavedPrompt?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<SavedPrompt?>(null) }
    var toast by remember { mutableStateOf("") }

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
            toast = "已复制提示词（${text.length} 字）"
        }.getOrElse { toast = "复制失败：${it.message ?: "未知错误"}" }
    }

    fun openNew() {
        editing = SavedPrompt(id = PromptOps.newId())
        showEditor = true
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
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BrandTokens.BrandPaper)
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
            LazyColumn(
                Modifier.fillMaxSize().padding(pad).padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item { Spacer(Modifier.height(2.dp)) }
                items(items, key = { it.id }) { item ->
                    PromptCard(
                        item = item,
                        onCopy = { copy(item.content) },
                        onEdit = { editing = item; showEditor = true },
                        onDelete = { confirmDelete = item }
                    )
                }
                item { Spacer(Modifier.height(12.dp)) }
            }
        }
    }

    if (showEditor && editing != null) {
        PromptEditorDialog(
            initial = editing!!,
            onSave = { title, content ->
                val next = editing!!.copy(title = title.trim(), content = content)
                items = PromptStore.upsert(context, next)
                showEditor = false
                toast = "已保存"
            },
            onDismiss = { showEditor = false }
        )
    }

    confirmDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("删除提示词") },
            text = { Text("确定删除「${target.title.ifBlank { "未命名" }}」吗？此操作不可撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    items = PromptStore.remove(context, target.id)
                    confirmDelete = null
                    toast = "已删除"
                }) { Text("删除", color = BrandTokens.BrandRed) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun PromptCard(
    item: SavedPrompt,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFFFFFFF))
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(
                item.title.ifBlank { "未命名" },
                fontSize = 14.sp, fontWeight = FontWeight.Bold, color = BrandTokens.BrandInk,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                item.content.ifBlank { "（空）" },
                fontSize = 11.sp, color = Color(0xFF777777), lineHeight = 16.sp,
                maxLines = 3, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(6.dp))
            Text(
                formatTime(item.updatedAt) + " · ${item.content.length} 字",
                fontSize = 10.sp, color = Color(0xFFAAAAAA)
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = onCopy,
                    modifier = Modifier.height(38.dp).defaultMinSize(minWidth = 110.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = BrandTokens.BrandRed)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("一键复制", fontSize = 12.sp)
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(
                    onClick = onEdit,
                    modifier = Modifier.height(38.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = BrandTokens.BrandInk)
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("编辑", fontSize = 12.sp)
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "删除", tint = Color(0xFF999999),
                        modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
private fun PromptEditorDialog(
    initial: SavedPrompt,
    onSave: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var title by remember { mutableStateOf(initial.title) }
    var content by remember { mutableStateOf(initial.content) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.title.isBlank()) "新增提示词" else "编辑提示词") },
        text = {
            Column {
                OutlinedTextField(
                    value = title, onValueChange = { title = it },
                    label = { Text("名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = content, onValueChange = { content = it },
                    label = { Text("提示词内容") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 360.dp),
                    maxLines = 12
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(title, content) }, enabled = content.isNotBlank()) {
                Text("保存", color = BrandTokens.BrandRed)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

private fun formatTime(ts: Long): String {
    if (ts <= 0L) return ""
    return runCatching {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ts))
    }.getOrDefault("")
}
