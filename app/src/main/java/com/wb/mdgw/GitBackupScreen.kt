package com.wb.mdgw

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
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
 * 布局沿用全 App 紧凑规范：页面边距 12dp、模块间距 8dp、卡片内边距 8~10dp、
 * 字号 10~13sp，说明文字尽量与标题同行，减少纵向占用。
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
    var templateStatus by remember {
        mutableStateOf(GitBackupManager.TemplateDirStatus("", false, false, 0, 0))
    }

    fun refreshHistory() {
        scope.launch {
            history = withContext(Dispatchers.IO) { GitBackupManager.history(context) }
            localOrigin = withContext(Dispatchers.IO) { GitBackupManager.localOrigin(context) }
            templateStatus = withContext(Dispatchers.IO) { GitBackupManager.templateDirStatus(context) }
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
                title = { Text("Git 备份", fontSize = 16.sp) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "返回", modifier = Modifier.size(20.dp))
                    }
                },
                modifier = Modifier.height(52.dp)
            )
        }
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // 隐私提醒（唯一会外传数据的功能）——收紧为小字块
            Surface(
                shape = UI_RADIUS_SM,
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "此功能会把便签、日程、档案、草稿、设置及所选附加目录上传到你配置的远程仓库。请用私有仓库并妥善保管令牌；数据一旦推送，无法在 App 内撤回。",
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(8.dp)
                )
            }

            // 标题行：说明并入行尾，省一整行高度
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("仓库配置", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Text(
                    "Gitee 用户名必填；GitHub 留空",
                    fontSize = 10.sp,
                    color = Color(0xFF999999)
                )
            }

            // 本地仓库实际绑定的地址（改了地址却还推旧仓库时一眼可见）
            if (localOrigin.isNotBlank()) {
                val mismatch = localOrigin.trim() != config.repoUrl.trim()
                Surface(
                    shape = UI_RADIUS_SM,
                    color = if (mismatch) MaterialTheme.colorScheme.errorContainer
                    else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                        Text(
                            if (mismatch) "⚠ 当前实际推送目标（与填写地址不一致，备份时自动重建）" else "当前推送目标",
                            fontSize = 10.sp,
                            color = if (mismatch) MaterialTheme.colorScheme.onErrorContainer else Color(0xFF888888)
                        )
                        Text(
                            localOrigin,
                            fontSize = 11.sp,
                            color = if (mismatch) MaterialTheme.colorScheme.onErrorContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Field("仓库地址（HTTPS）", config.repoUrl, "https://gitee.com/用户名/仓库.git") {
                update { c -> c.copy(repoUrl = it) }
            }
            Field("用户名", config.username, "Gitee 用户名；GitHub 留空") {
                update { c -> c.copy(username = it) }
            }
            Field("访问令牌", config.token, "私人令牌 / Personal Access Token", password = true) {
                update { c -> c.copy(token = it) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) {
                    Field("分支", config.branch, "main") { update { c -> c.copy(branch = it) } }
                }
                Box(Modifier.weight(1f)) {
                    Field("提交作者", config.authorName, "陈律工具箱") {
                        update { c -> c.copy(authorName = it) }
                    }
                }
            }
            Field("作者邮箱", config.authorEmail, "backup@chenlv.local") {
                update { c -> c.copy(authorEmail = it) }
            }

            // 内置文书模板目录：App 已有全文件权限，直接遍历，无需 SAF 手动授权
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("文书模板目录", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    scope.launch {
                        templateStatus = withContext(Dispatchers.IO) { GitBackupManager.templateDirStatus(context) }
                    }
                }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("重新扫描", fontSize = 12.sp)
                }
            }
            val tpl = templateStatus
            val tplText = when {
                !tpl.hasAccess -> "未开启「所有文件访问」权限，无法备份。请在系统设置中为本 App 开启后重试。"
                !tpl.exists -> "目录不存在：${tpl.path}"
                else -> "${tpl.path} · ${tpl.fileCount} 个文件" +
                    if (tpl.overLimit > 0) "（${tpl.overLimit} 个超 100MB 将跳过）" else ""
            }
            Text(tplText, fontSize = 11.sp, lineHeight = 15.sp,
                color = if (tpl.hasAccess && tpl.exists) Color(0xFF666666) else BrandTokens.BrandRed)
            Text(
                "该目录（默认 /sdcard/pylaw/mb，可在「生成文书」中修改）随每次备份自动上传到仓库 ${GitBackupCore.EXTRA_DIR}/${GitBackupCore.TEMPLATE_SLOT}/，无需手动添加；回退时不会写回本机模板。",
                fontSize = 10.sp, lineHeight = 14.sp, color = Color(0xFF999999)
            )

            // 附加目录：用户指定的外部目录一并推送到仓库 extra/<id>/<目录名>/ 下
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("附加目录", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { addDirLauncher.launch(null) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("添加目录", fontSize = 12.sp)
                }
            }
            Text(
                "所选目录会推送到仓库 extra/<标识>/<目录名>/ 下（单文件上限 100MB，超限文件会在备份结果中提示），回退时写回原目录；授权失效会自动跳过。",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = Color(0xFF999999)
            )
            if (config.extraDirs.isEmpty()) {
                Text("未添加，仅备份应用数据与设置", fontSize = 11.sp, color = Color(0xFF999999))
            } else {
                config.extraDirs.forEach { dir ->
                    Surface(
                        shape = UI_RADIUS_SM,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.Folder, contentDescription = null,
                                tint = BrandTokens.BrandRed,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(dir.name, fontSize = 12.sp)
                                Text(
                                    "仓库内：extra/${dir.id}/${dir.name}",
                                    fontSize = 10.sp,
                                    color = Color(0xFF999999)
                                )
                            }
                            IconButton(
                                onClick = {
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
                                },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "移除目录", tint = BrandTokens.BrandRed,
                                    modifier = Modifier.size(18.dp))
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
                    enabled = !busy,
                    modifier = Modifier.height(40.dp)
                ) {
                    Text(if (busy) "备份中…" else "备份并推送", fontSize = 13.sp)
                }
                OutlinedButton(
                    onClick = {
                        GitBackupConfigStore.clearToken(context)
                        config = config.copy(token = "")
                        status = "已清除本机保存的令牌"
                    },
                    modifier = Modifier.height(40.dp)
                ) { Text("清除令牌", fontSize = 13.sp) }
            }

            if (status.isNotBlank()) {
                Text(status, fontSize = 11.sp, color = BrandTokens.BrandRed, lineHeight = 15.sp)
            }

            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("提交历史", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { refreshHistory() }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("刷新", fontSize = 12.sp)
                }
            }

            if (history.isEmpty()) {
                Text("暂无提交记录", fontSize = 11.sp, color = Color(0xFF999999))
            } else {
                history.forEach { commit ->
                    // 本 App 的备份提交以「备份 」开头；其他是首次 clone 带下来的仓库原有提交，
                    // 它们不含本 App 的数据文件，回退只会误覆盖，因此不提供回退入口。
                    val isBackup = commit.message.startsWith("备份 ")
                    Surface(
                        shape = UI_RADIUS_SM,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { if (isBackup) confirmRestore = commit }
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(commit.message, fontSize = 12.sp)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "${commit.shortId} · ${formatTime(commit.timeMillis)}",
                                        fontSize = 10.sp,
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
                                IconButton(
                                    onClick = { confirmRestore = commit },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Delete, contentDescription = "回退到此版本",
                                        tint = BrandTokens.BrandRed, modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Text(
                "仅「本 App 备份」可回退；「仓库原有提交」是首次连接时带下来的历史，不含本 App 数据。回退只恢复该版本数据与附加目录，不删除之后新增的文件；数据恢复后需重启 App。",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = Color(0xFF999999)
            )
        }
    }

    confirmRestore?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmRestore = null },
            title = { Text("回退到该版本？", fontSize = 15.sp) },
            text = { Text("将用 ${target.shortId} 的数据覆盖当前数据，覆盖后需重启 App。确定继续？", fontSize = 13.sp) },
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

/** 紧凑字段：浮动小字 label + 固定 50dp 高，比默认 56dp 输入框省一截 */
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
        label = { Text(label, fontSize = 11.sp) },
        placeholder = { Text(placeholder, fontSize = 10.sp) },
        singleLine = true,
        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp),
        shape = UI_RADIUS_SM,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        modifier = Modifier.fillMaxWidth().height(50.dp)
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
