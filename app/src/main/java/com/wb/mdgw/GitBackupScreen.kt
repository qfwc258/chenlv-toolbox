package com.wb.mdgw

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Git 备份全屏页：配置远程私有仓库 → 提交并推送 → 查看历史 → 回退。
 *
 * 与设置页原有的 zip 备份并存：zip 是本地快照，这里是远程版本历史。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GitBackupScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var config by remember { mutableStateOf(GitBackupConfigStore.load(context)) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var history by remember { mutableStateOf<List<GitBackupManager.CommitInfo>>(emptyList()) }
    var confirmRestore by remember { mutableStateOf<GitBackupManager.CommitInfo?>(null) }

    fun refreshHistory() {
        scope.launch {
            history = withContext(Dispatchers.IO) { GitBackupManager.history(context) }
        }
    }

    LaunchedEffect(Unit) { refreshHistory() }

    fun update(mutate: (GitBackupConfigStore.Config) -> GitBackupConfigStore.Config) {
        config = mutate(config)
        GitBackupConfigStore.save(context, config)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Git 备份") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 隐私提醒：这是唯一会外传数据的功能
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                )
            ) {
                Text(
                    "此功能会把便签、日程、档案、草稿与设置上传到你配置的远程仓库。请使用私有仓库并妥善保管访问令牌；数据一旦推送，无法在本 App 内撤回。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(12.dp)
                )
            }

            Text("仓库配置", fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            Text(
                "GitHub 令牌需勾选 repo 权限；Gitee 令牌需仓库读写权限。请勿把令牌写进仓库地址。",
                fontSize = 11.sp,
                color = Color(0xFF999999)
            )

            Field(label = "仓库地址（HTTPS）", value = config.repoUrl, placeholder = "https://github.com/用户名/仓库.git") { value ->
                update { c -> c.copy(repoUrl = value) }
            }
            Field(label = "用户名", value = config.username, placeholder = "GitHub 留空；Gitee 填你的用户名") {
                update { c -> c.copy(username = it) }
            }
            Field(
                label = "访问令牌 Token",
                value = config.token,
                placeholder = "私人令牌 / Personal Access Token",
                password = true
            ) { update { c -> c.copy(token = it) } }
            Field(label = "分支", value = config.branch, placeholder = "main") {
                update { c -> c.copy(branch = it) }
            }
            Field(label = "提交作者", value = config.authorName, placeholder = "陈律工具箱") {
                update { c -> c.copy(authorName = it) }
            }
            Field(label = "作者邮箱", value = config.authorEmail, placeholder = "backup@chenlv.local") {
                update { c -> c.copy(authorEmail = it) }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        if (!config.ready) {
                            status = "请先填写仓库地址与访问令牌"
                            return@Button
                        }
                        busy = true
                        status = "正在提交并推送…"
                        scope.launch {
                            val outcome = withContext(Dispatchers.IO) {
                                GitBackupManager.backup(context, config)
                            }
                            status = outcome.message
                            busy = false
                            if (outcome.ok) refreshHistory()
                            Toast.makeText(context, outcome.message, Toast.LENGTH_LONG).show()
                        }
                    },
                    enabled = !busy
                ) {
                    Text(if (busy) "备份中…" else "备份并推送")
                }
                OutlinedButton(onClick = {
                    GitBackupConfigStore.clearToken(context)
                    config = config.copy(token = "")
                    status = "已清除本机保存的令牌"
                }) { Text("清除令牌") }
            }

            if (status.isNotBlank()) {
                Text(status, fontSize = 12.sp, color = BrandTokens.BrandRed)
            }

            Divider()

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("提交历史", fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { refreshHistory() }) { Text("刷新", fontSize = 12.sp) }
            }

            if (history.isEmpty()) {
                Text("暂无提交记录", fontSize = 12.sp, color = Color(0xFF999999))
            } else {
                history.forEach { commit ->
                    Card(
                        Modifier
                            .fillMaxWidth()
                            .clickable { confirmRestore = commit }
                    ) {
                        Row(
                            Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(commit.message, fontSize = 13.sp)
                                Text(
                                    "${commit.shortId} · ${formatTime(commit.timeMillis)}",
                                    fontSize = 11.sp,
                                    color = Color(0xFF999999)
                                )
                            }
                            IconButton(onClick = { confirmRestore = commit }) {
                                Icon(Icons.Default.Delete, contentDescription = "回退到此版本", tint = BrandTokens.BrandRed)
                            }
                        }
                    }
                }
            }

            Text(
                "回退只恢复该版本包含的数据文件，不会删除之后新增的文件；恢复后需重启 App 才能生效。",
                fontSize = 11.sp,
                color = Color(0xFF999999)
            )
        }
    }

    confirmRestore?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmRestore = null },
            title = { Text("回退到该版本？") },
            text = { Text("将用 ${target.shortId} 的数据覆盖当前数据，覆盖后需重启 App。确定继续？") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val n = runCatching {
                            withContext(Dispatchers.IO) { GitBackupManager.restore(context, target.id) }
                        }.getOrElse {
                            Toast.makeText(context, "回退失败：${it.message}", Toast.LENGTH_LONG).show()
                            null
                        }
                        if (n != null) {
                            Toast.makeText(context, "已恢复 $n 个文件，请重启 App", Toast.LENGTH_LONG).show()
                        }
                        confirmRestore = null
                    }
                }) { Text("回退", color = BrandTokens.BrandRed) }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    placeholder: String,
    password: Boolean = false,
    onValue: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        label = { Text(label) },
        placeholder = { Text(placeholder, fontSize = 11.sp) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next)
    )
}

private fun formatTime(ms: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(ms))
