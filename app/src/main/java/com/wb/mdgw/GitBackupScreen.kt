package com.wb.mdgw

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.Folder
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
    var localOrigin by remember { mutableStateOf("") }
    var confirmRestore by remember { mutableStateOf<GitBackupManager.CommitInfo?>(null) }

    fun refreshHistory() {
        scope.launch {
            history = withContext(Dispatchers.IO) { GitBackupManager.history(context) }
            localOrigin = withContext(Dispatchers.IO) { GitBackupManager.localOrigin(context) }
        }
    }

    LaunchedEffect(Unit) { refreshHistory() }

    fun update(mutate: (GitBackupConfigStore.Config) -> GitBackupConfigStore.Config) {
        config = mutate(config)
        GitBackupConfigStore.save(context, config)
    }

    // 系统文件选择器：添加附加目录并申请持久读写授权（重启后仍有效）
    val addDirLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val granted = runCatching {
            context.contentResolver.takePersistableUriPermission(uri, flags)
        }.isSuccess
        if (!granted) {
            status = "无法获取该目录的持久访问权限，请重试"
            return@rememberLauncherForActivityResult
        }
        val id = GitBackupCore.extraDirId(uri.toString())
        if (config.extraDirs.any { it.id == id }) {
            status = "该目录已添加"
        } else {
            val name = treeDisplayName(uri)
            update { c -> c.copy(extraDirs = c.extraDirs + GitBackupCore.ExtraDir(id, uri.toString(), name)) }
            status = "已添加目录：$name"
        }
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
                    "此功能会把便签、日程、档案、草稿、设置以及你选择的附加目录上传到你配置的远程仓库。请使用私有仓库并妥善保管访问令牌；数据一旦推送，无法在本 App 内撤回。",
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

            // 显示本地仓库实际绑定的地址，让"改了地址却还推旧仓库"一眼可见
            if (localOrigin.isNotBlank()) {
                val mismatch = localOrigin.trim() != config.repoUrl.trim()
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (mismatch) MaterialTheme.colorScheme.errorContainer
                        else MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            if (mismatch) "⚠ 当前实际推送目标（与上方填写的地址不一致，备份时会自动重建）"
                            else "当前推送目标",
                            fontSize = 11.sp,
                            color = if (mismatch) MaterialTheme.colorScheme.onErrorContainer else Color(0xFF777777)
                        )
                        Text(
                            localOrigin,
                            fontSize = 12.sp,
                            color = if (mismatch) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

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

            // 附加目录：把用户指定的外部目录一并推送到仓库 extra/ 下
            Divider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("附加目录", fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { addDirLauncher.launch(null) }) { Text("添加目录", fontSize = 12.sp) }
            }
            Text(
                "选择后会把该目录的文件一并推送到仓库 extra/ 下（单文件上限 10MB）；回退时会写回原目录。授权可能被系统在设置里撤销，届时会跳过该目录。",
                fontSize = 11.sp,
                color = Color(0xFF999999)
            )
            if (config.extraDirs.isEmpty()) {
                Text("未添加，仅备份应用数据与设置", fontSize = 12.sp, color = Color(0xFF999999))
            } else {
                config.extraDirs.forEach { dir ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.Folder, contentDescription = null,
                                tint = BrandTokens.BrandRed,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(dir.name, fontSize = 13.sp)
                                Text("仓库标识 ${dir.id}", fontSize = 10.sp, color = Color(0xFF999999))
                            }
                            IconButton(onClick = {
                                val uri = runCatching { Uri.parse(dir.uri) }.getOrNull()
                                if (uri != null) {
                                    runCatching {
                                        context.contentResolver.releasePersistableUriPermission(
                                            uri,
                                            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                                        )
                                    }
                                }
                                update { c -> c.copy(extraDirs = c.extraDirs.filter { it.id != dir.id }) }
                                status = "已移除目录：${dir.name}"
                            }) {
                                Icon(Icons.Default.Delete, contentDescription = "移除目录", tint = BrandTokens.BrandRed)
                            }
                        }
                    }
                }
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
                            // 兜底捕获 Throwable：JGit 内部可能抛 Error（如反射失败），
                            // 不能让后台线程的异常把整个 App 杀掉。
                            val outcome = withContext(Dispatchers.IO) {
                                runCatching { GitBackupManager.backup(context, config) }.getOrElse { e ->
                                    GitBackupManager.BackupOutcome(
                                        ok = false,
                                        message = "备份失败：${GitBackupCore.redact(e.message ?: e.javaClass.simpleName, config.token)}"
                                    )
                                }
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
                    // 本 App 的备份提交以「备份 」开头；其他是首次 clone 带下来的仓库原有提交，
                    // 它们不含本 App 的数据文件，回退只会误覆盖，因此不提供回退入口。
                    val isBackup = commit.message.startsWith("备份 ")
                    Card(
                        Modifier
                            .fillMaxWidth()
                            .clickable { if (isBackup) confirmRestore = commit }
                    ) {
                        Row(
                            Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(commit.message, fontSize = 13.sp)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "${commit.shortId} · ${formatTime(commit.timeMillis)}",
                                        fontSize = 11.sp,
                                        color = Color(0xFF999999)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        if (isBackup) "本 App 备份" else "仓库原有提交",
                                        fontSize = 10.sp,
                                        color = if (isBackup) BrandTokens.BrandRed else Color(0xFF999999)
                                    )
                                }
                            }
                            if (isBackup) {
                                IconButton(onClick = { confirmRestore = commit }) {
                                    Icon(Icons.Default.Delete, contentDescription = "回退到此版本", tint = BrandTokens.BrandRed)
                                }
                            }
                        }
                    }
                }
            }

            Text(
                "仅「本 App 备份」的提交可回退；「仓库原有提交」是首次连接仓库时带下来的历史，不含本 App 数据。回退只恢复该版本的数据文件与附加目录，不删除之后新增的文件；应用数据恢复后需重启 App 才能生效。",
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

/** 从 SAF tree URI 中取出可读的目录名（如 primary:Documents → Documents） */
private fun treeDisplayName(uri: Uri): String {
    val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
        ?: return "附加目录"
    return docId.substringAfter(':', docId).ifBlank { "附加目录" }
}
