package com.wb.mdgw

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.widget.Toast
import com.wb.mdgw.docgen.DocTemplateDir
import java.io.File
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wb.mdgw.pptx.PptThemes
import com.wb.mdgw.pptx.hexToColor
import com.wb.mdgw.update.UpdateManager
import com.wb.mdgw.update.rememberUpdateController
import com.wb.mdgw.wechat.CssEditDialog
import com.wb.mdgw.wechat.ThemePreset
import com.wb.mdgw.wechat.ThemeStorage

/**
 * 「设置」Tab：统一收纳全局/公文/公众号/PPTX 的全部偏好设置。
 *
 * 所有控件直接读写 [AppSettings]（单一数据源），改动即时同步到各功能 Tab；
 * 持久化由 AppSettings 内部落到各自的 Store。
 */
@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val darkMode by AppSettings.darkMode.collectAsState()
    val wordSpec by AppSettings.wordSpec.collectAsState()
    val smartQuotes by AppSettings.smartQuotes.collectAsState()
    val pageNumber by AppSettings.pageNumber.collectAsState()
    val titleFont by AppSettings.titleFont.collectAsState()
    val signRightChars by AppSettings.signRightChars.collectAsState()
    val wechatTheme by AppSettings.wechatTheme.collectAsState()
    val pptxTone by AppSettings.pptxTone.collectAsState()
    val pptxAutoPaginate by AppSettings.pptxAutoPaginate.collectAsState()
    var showAbout by remember { mutableStateOf(false) }
    var showCss by remember { mutableStateOf(false) }
    var confirmRestore by remember { mutableStateOf<Uri?>(null) }
    var backupBusy by remember { mutableStateOf(false) }
    var gitBackupOpen by remember { mutableStateOf(false) }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) confirmRestore = uri
    }
    var toneInput by remember { mutableStateOf(pptxTone) }
    // 执业档案：编辑中的草稿，点「保存执业档案」才落盘，避免边输边存产生半截数据
    val lawyerProfile by AppSettings.lawyerProfile.collectAsState()
    var profileDraft by remember(lawyerProfile) { mutableStateOf(lawyerProfile) }
    var profileSaved by remember { mutableStateOf(false) }
    val updateController = rememberUpdateController()
    val hasUpdate by UpdateManager.hasUpdate.collectAsState()

    // 全局默认输出目录：与文书模板目录共用「所有文件访问」权限
    var outputDirDraft by remember { mutableStateOf(SettingsStore.outputDir(context)) }
    var outputSavedTick by remember { mutableIntStateOf(0) }
    var storageAccessTick by remember { mutableIntStateOf(0) }
    val hasStorageAccess = remember(storageAccessTick) { DocTemplateDir.hasAccess(context) }
    val effectiveOutput = remember(outputSavedTick, storageAccessTick) { FileUtils.outputLocationText(context) }
    val pickOutputDirLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val path = treeUriToAbsolutePath(uri)
            if (path != null) outputDirDraft = path
            else Toast.makeText(context, "无法识别该目录路径，请手动输入 /sdcard 下的绝对路径", Toast.LENGTH_LONG).show()
        }
    }
    val manageStorageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        storageAccessTick++
    }
    val readPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        storageAccessTick++
    }

    fun requestStorageAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:" + context.packageName)
            }
            runCatching { manageStorageLauncher.launch(intent) }.onFailure {
                manageStorageLauncher.launch(Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            readPermLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    fun applyOutputDir(raw: String) {
        val norm = FileUtils.normalizeOutputDir(raw)
        if (norm == null) {
            Toast.makeText(context, "请输入外部存储下的绝对路径，如 /sdcard/pylaw/输出", Toast.LENGTH_LONG).show()
            return
        }
        if (norm.isNotEmpty()) {
            if (!hasStorageAccess) {
                Toast.makeText(context, "请先授予「所有文件访问」权限，再使用自定义目录", Toast.LENGTH_LONG).show()
                return
            }
            val dir = File(norm)
            if (!(dir.exists() || dir.mkdirs()) || !dir.isDirectory) {
                Toast.makeText(context, "无法创建该目录，请检查路径或权限", Toast.LENGTH_LONG).show()
                return
            }
        }
        SettingsStore.saveOutputDir(context, norm)
        outputDirDraft = norm
        outputSavedTick++
        Toast.makeText(
            context,
            if (norm.isEmpty()) "已恢复默认保存位置" else "已设置默认保存位置：$norm",
            Toast.LENGTH_SHORT
        ).show()
    }

    if (gitBackupOpen) {
        GitBackupScreen(onBack = { gitBackupOpen = false })
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = UI_SPACE_CARD)
    ) {
        // ---------- 通用 ----------
        SettingsGroup("通用") {
            SettingsRow(title = "深色模式", desc = "夜间护眼，全局生效") {
                Switch(
                    checked = darkMode,
                    onCheckedChange = { AppSettings.setDarkMode(context, it) }
                )
            }
            // 全局默认输出目录：所有导出的公共副本统一落盘位置
            WSectionLabel("默认保存位置")
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(UI_RADIUS_MD)
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "当前生效：$effectiveOutput",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = outputDirDraft,
                    onValueChange = { outputDirDraft = it },
                    label = { Text("自定义输出目录（留空为默认）", fontSize = 12.sp) },
                    placeholder = { Text("如 /sdcard/pylaw/输出", fontSize = 12.sp) },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = { pickOutputDirLauncher.launch(null) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                    ) { Text("选择目录", fontSize = 12.sp) }
                    TextButton(onClick = { applyOutputDir(outputDirDraft) }) {
                        Text("保存", fontSize = 13.sp)
                    }
                    TextButton(onClick = {
                        outputDirDraft = ""
                        applyOutputDir("")
                    }) { Text("恢复默认", fontSize = 12.sp) }
                }
                if (!hasStorageAccess) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "自定义目录需「所有文件访问」权限；未授权时自动使用默认位置",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { requestStorageAccess() }) {
                            Text("授权", fontSize = 12.sp)
                        }
                    }
                }
                Text(
                    "Word / PDF / PPTX、拆分与合并产物、截图排版及数据备份的公共副本都会保存到此目录；应用内「打开 / 分享」不受影响。",
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            SettingsRow(title = "关于", desc = "版本、开发者与联系方式") {
                TextButton(onClick = { showAbout = true }) {
                    Text("查看", fontSize = 14.sp)
                }
            }
            // 检查更新：有新版时标题旁亮红点，描述变为「发现新版本」
            SettingsRow(
                title = "检查更新",
                desc = if (hasUpdate) "发现新版本，点击查看"
                else "当前版本 v${BuildConfig.VERSION_NAME}"
            ) {
                if (updateController.checking) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (hasUpdate) {
                            Box(
                                Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(BrandTokens.BrandRed)
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        TextButton(onClick = { updateController.check() }) {
                            Text("检查", fontSize = 14.sp)
                        }
                    }
                }
            }
            // 崩溃日志：仅存本机，用户主动导出给开发者排查（不外传）
            var crashCount by remember { mutableStateOf(CrashLogStore.files(context).size) }
            SettingsRow(
                title = "崩溃日志",
                desc = if (crashCount == 0) "暂无记录（日志仅存本机，不会上传）"
                else "已记录 $crashCount 条，可导出给开发者排查"
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (crashCount > 0) {
                        TextButton(onClick = {
                            val f = CrashLogStore.export(context)
                            if (f != null) {
                                runCatching {
                                    context.startActivity(
                                        FileUtils.shareIntent(
                                            FileUtils.writeCache(context, f.name, f.readBytes()),
                                            "崩溃日志",
                                            "text/plain"
                                        )
                                    )
                                }.onFailure {
                                    Toast.makeText(context, "导出失败：${it.message}", Toast.LENGTH_SHORT).show()
                                }
                            } else {
                                Toast.makeText(context, "暂无崩溃日志", Toast.LENGTH_SHORT).show()
                            }
                        }) { Text("导出", fontSize = 14.sp) }
                        TextButton(onClick = {
                            CrashLogStore.clear(context)
                            crashCount = 0
                            Toast.makeText(context, "已清除崩溃日志", Toast.LENGTH_SHORT).show()
                        }) { Text("清除", fontSize = 14.sp) }
                    } else {
                        Text("—", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            // 数据备份：本地全量导出 / 覆盖恢复（恢复后需重启，Store 内有内存缓存）
            SettingsRow(
                title = "数据备份",
                desc = "导出便签、日程、档案、草稿与设置；恢复将覆盖现有数据"
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        backupBusy = true
                        val saved = BackupManager.export(context)
                        backupBusy = false
                        if (saved != null) {
                            Toast.makeText(context, "备份已保存：${saved.displayPath}", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(context, "备份失败", Toast.LENGTH_SHORT).show()
                        }
                    }) { Text(if (backupBusy) "导出中…" else "导出", fontSize = 14.sp) }
                    TextButton(onClick = { restoreLauncher.launch(arrayOf("application/zip", "*/*")) }) {
                        Text("恢复", fontSize = 14.sp)
                    }
                }
            }
            // Git 备份：远程私有仓库 + 提交历史 + 回退（数据会上传，需用户自行配置）
            SettingsRow(
                title = "Git 备份",
                desc = "推送到私有仓库，保留历史版本；数据将上传至远程"
            ) {
                TextButton(onClick = { gitBackupOpen = true }) {
                    Text("配置", fontSize = 14.sp)
                }
            }
        }

        // ---------- 公文 ----------
        SettingsGroup("公文") {
            WSectionLabel("排版规范")
            GovDocSpec.ALL_PRESETS.forEach { spec ->
                val sel = wordSpec == spec
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(UI_RADIUS_MD)
                        .background(if (sel) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .clickable { AppSettings.chooseWordSpec(context, spec) }
                        .padding(horizontal = UI_SPACE_CARD, vertical = 8.dp)
                ) {
                    RadioButton(
                        selected = sel,
                        onClick = { AppSettings.chooseWordSpec(context, spec) },
                        colors = RadioButtonDefaults.colors(selectedColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(UI_SPACE_CARD))
                    Column(Modifier.weight(1f)) {
                        Text(spec.specName, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(
                            when (spec.specName) {
                                "国标通用" -> "默认标准格式"
                                "诉讼文书" -> "适配诉讼卷宗页边距"
                                "行政机关" -> "严格符合 GB/T 9704"
                                else -> ""
                            },
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            SettingsRow(title = "智能引号", desc = "英文直引号自动转中文弯引号") {
                Switch(
                    checked = smartQuotes,
                    onCheckedChange = { AppSettings.setSmartQuotes(context, it) }
                )
            }
            SettingsRow(title = "添加页码", desc = "Word 写入页脚、PDF 底部居中阿拉伯数字") {
                Switch(
                    checked = pageNumber,
                    onCheckedChange = { AppSettings.setPageNumber(context, it) }
                )
            }
            SettingsRow(title = "落款右缩进", desc = "落款块第一行距右边界的汉字数，后续行与第一行左齐，0 为贴右边距") {
                OutlinedButton(
                    onClick = { AppSettings.setSignRightChars(context, signRightChars - 1) },
                    enabled = signRightChars > 0,
                    modifier = Modifier.size(36.dp),
                    contentPadding = PaddingValues(0.dp)
                ) { Text("−", fontSize = 16.sp) }
                Text(
                    "${signRightChars} 字",
                    fontSize = 14.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = UI_SPACE_CARD)
                )
                OutlinedButton(
                    onClick = { AppSettings.setSignRightChars(context, signRightChars + 1) },
                    enabled = signRightChars < 8,
                    modifier = Modifier.size(36.dp),
                    contentPadding = PaddingValues(0.dp)
                ) { Text("＋", fontSize = 16.sp) }
            }

            WSectionLabel("主标题字体")
            Text(
                "部分手机无小标宋，可切换黑体避免异常",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(MdToGongwen.FONT_XIAOBIAO to "小标宋", MdToGongwen.FONT_HEI to "黑体").forEach { (v, label) ->
                    FilterChip(
                        selected = titleFont == v,
                        onClick = { AppSettings.setTitleFont(context, v) },
                        label = { Text(label, fontSize = 14.sp, maxLines = 1, softWrap = false) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // ---------- 公众号 ----------
        SettingsGroup("公众号") {
            WSectionLabel("主题")
            ThemePreset.THEMES.forEach { theme ->
                val sel = wechatTheme == theme.key
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(UI_RADIUS_MD)
                        .background(if (sel) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .clickable { AppSettings.setWechatTheme(context, theme.key) }
                        .padding(horizontal = UI_SPACE_CARD, vertical = 8.dp)
                ) {
                    RadioButton(
                        selected = sel,
                        onClick = { AppSettings.setWechatTheme(context, theme.key) },
                        colors = RadioButtonDefaults.colors(selectedColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(UI_SPACE_CARD))
                    Text(theme.name, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(UI_SPACE_CARD)
            ) {
                OutlinedButton(
                    onClick = { showCss = true },
                    modifier = Modifier.weight(1f).height(40.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                ) {
                    Icon(Icons.Default.Edit, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("自定义 CSS", fontSize = 12.sp, maxLines = 1, softWrap = false)
                }
                OutlinedButton(
                    onClick = {
                        AppSettings.resetWechatCss(context)
                        Toast.makeText(context, "已恢复当前主题默认样式", Toast.LENGTH_SHORT).show()
                    },
                    enabled = ThemeStorage.hasCustom(context, wechatTheme),
                    modifier = Modifier.weight(1f).height(40.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                ) {
                    Icon(Icons.Default.RestartAlt, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("恢复默认", fontSize = 12.sp, maxLines = 1, softWrap = false)
                }
            }
        }

        // ---------- PPTX ----------
        SettingsGroup("PPTX") {
            WSectionLabel("色调")
            Text(
                "主色调贯穿封面、章节色块、标题与强调，点色板或输入色值",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 6.dp)
            )
            // 色板（12 色平铺两行，点选即生效）
            PptThemes.CUSTOM_PALETTE.chunked(6).forEach { rowColors ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                ) {
                    rowColors.forEach { c ->
                        val isSel = c.equals(pptxTone, true)
                        val color = hexToColor(c)
                        Box(
                            Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(color)
                                .then(
                                    if (isSel) {
                                        Modifier.border(3.dp, MaterialTheme.colorScheme.primary, CircleShape)
                                    } else {
                                        Modifier.border(1.2.dp, Color.Black.copy(alpha = 0.15f), CircleShape)
                                    }
                                )
                                // 无障碍：色块没有文字标签，必须显式声明「是什么 + 是否选中」，
                                // 否则 TalkBack 只会读成「未加标签的按钮」
                                .semantics(mergeDescendants = true) {
                                    contentDescription = "主题色 $c"
                                    role = Role.RadioButton
                                    selected = isSel
                                }
                                .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {
                                    toneInput = c
                                    AppSettings.setPptxTone(context, c)
                                }
                        ) {
                            if (isSel) {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(15.dp).align(Alignment.Center)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                }
            }
            // 自定义色值输入（6 位 hex，输满即生效）
            OutlinedTextField(
                value = toneInput,
                onValueChange = { v ->
                    toneInput = v.uppercase().filter { it.isDigit() || it in 'A'..'F' }.take(6)
                    if (toneInput.length == 6) AppSettings.setPptxTone(context, toneInput)
                },
                label = { Text("自定义色值（如 2E5FA3）", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            )

            SettingsRow(title = "自动分页", desc = "超长内容自动拆分为多页") {
                Switch(
                    checked = pptxAutoPaginate,
                    onCheckedChange = { AppSettings.setPptxAutoPaginate(context, it) }
                )
            }
        }

        // ---------- 律师个人执业档案 ----------
        SettingsGroup("我的执业档案") {
            Text(
                "填写一次，要素式文书代理人行可「一键带入」姓名、律所、执业证号与电话；仅存本机，不上传。",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 6.dp)
            )
            OutlinedTextField(
                value = profileDraft.name,
                onValueChange = { profileDraft = profileDraft.copy(name = it); profileSaved = false },
                label = { Text("律师姓名", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
            )
            OutlinedTextField(
                value = profileDraft.firmName,
                onValueChange = { profileDraft = profileDraft.copy(firmName = it); profileSaved = false },
                label = { Text("律师事务所", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
            )
            OutlinedTextField(
                value = profileDraft.licenseNo,
                onValueChange = { profileDraft = profileDraft.copy(licenseNo = it); profileSaved = false },
                label = { Text("执业证号", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
            )
            OutlinedTextField(
                value = profileDraft.phone,
                onValueChange = { profileDraft = profileDraft.copy(phone = it); profileSaved = false },
                label = { Text("联系电话", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = {
                    AppSettings.setLawyerProfile(context, profileDraft)
                    profileSaved = true
                    Toast.makeText(context, "执业档案已保存，要素式文书内可一键带入", Toast.LENGTH_SHORT).show()
                }) {
                    Text("保存执业档案", fontSize = 13.sp)
                }
                Spacer(Modifier.size(10.dp))
                if (profileSaved) {
                    Text("✓ 已保存", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                } else if (!lawyerProfile.isEmpty) {
                    Text("当前：${lawyerProfile.displayName}", fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }

    if (showAbout) AboutDialog(onDismiss = { showAbout = false })
    if (showCss) {
        CssEditDialog(
            initialCss = AppSettings.wechatCss.value,
            onDismiss = { showCss = false },
            onSave = { AppSettings.setWechatCss(context, it) }
        )
    }
    confirmRestore?.let { uri ->
        AlertDialog(
            onDismissRequest = { confirmRestore = null },
            title = { Text("恢复备份") },
            text = { Text("将用备份文件覆盖当前全部本地数据，覆盖后需重启 App 才能生效。确定继续？") },
            confirmButton = {
                TextButton(onClick = {
                    val n = runCatching { BackupManager.restore(context, uri) }.getOrElse {
                        Toast.makeText(context, "恢复失败：${it.message}", Toast.LENGTH_LONG).show()
                        -1
                    }
                    if (n > 0) Toast.makeText(context, "已恢复 $n 个文件，请重启 App", Toast.LENGTH_LONG).show()
                    confirmRestore = null
                }) { Text("恢复", color = BrandTokens.BrandRed) }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = null }) { Text("取消") } }
        )
    }
}

/** 把 SAF 目录 Uri 转为外部存储绝对路径（仅用于展示和 File 直写，权限仍由全文件访问提供）。 */
private fun treeUriToAbsolutePath(uri: Uri): String? = runCatching {
    val docId = DocumentsContract.getTreeDocumentId(uri) ?: return null
    val parts = docId.split(":", limit = 2)
    if (parts.size < 2) return null
    val base = when (parts[0]) {
        "primary" -> Environment.getExternalStorageDirectory().absolutePath
        "home" -> Environment.getExternalStorageDirectory().absolutePath
        else -> "/storage/${parts[0]}"
    }
    FileUtils.normalizeOutputDir("$base/${parts[1].trim('/')}")
        ?.replaceFirst("/storage/emulated/0", "/sdcard")
}.getOrNull()

// ---------- 分组与行 UI ----------

@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .clip(UI_RADIUS_LG)
            .background(MaterialTheme.colorScheme.surface)
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
            Text(
                title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
        }
        content()
    }
}

@Composable
private fun SettingsRow(
    title: String,
    desc: String? = null,
    trailing: @Composable RowScope.() -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium, fontSize = 14.sp)
            if (desc != null) {
                Text(
                    desc,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        trailing()
    }
}

@Composable
private fun WSectionLabel(text: String) {
    Text(
        text,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
    )
}
