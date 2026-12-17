package com.wb.mdgw

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import com.wb.mdgw.docgen.DocTemplateDir
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.revwalk.RevCommit
import org.eclipse.jgit.storage.file.FileRepositoryBuilder
import org.eclipse.jgit.transport.CredentialsProvider
import org.eclipse.jgit.transport.RefSpec
import org.eclipse.jgit.transport.URIish
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider
import org.eclipse.jgit.treewalk.TreeWalk
import java.io.File
import java.io.InputStream

/**
 * Git 备份：把应用数据以标准 git 仓库形式提交并推送到远程私有仓库。
 *
 * 数据范围与 zip 备份一致：filesDir 根 .json + filesDir 下共享配置目录的 .xml。
 * 仓库根目录下分 data/ 与 prefs/ 两个子目录，与 [BackupCore] 的路径规范一致。
 *
 * 所有网络操作都必须由调用方放到后台线程执行（UI 侧用 Dispatchers.IO）。
 */
object GitBackupManager {

    /** 附加目录诊断文件名（放在 extra/ 根，随备份一并推送，便于远程排查） */
    private const val DIAGNOSTIC_FILE = "_diagnostic.txt"

    /** 本地仓库位置（应用私有目录，不会进入 zip 备份范围） */
    fun localRepoDir(context: Context): File = File(context.filesDir, "git_backup/repo")

    /** 标准 SharedPreferences 目录（在 filesDir 的上一级，不是 filesDir/shared_prefs） */
    private fun prefsDir(context: Context): File = File(context.filesDir.parentFile, "shared_prefs")

    /** 绝不能进仓库的配置：里面存放远程访问令牌 */
    private val EXCLUDED_PREFS = setOf("git_backup_config.xml")

    data class BackupOutcome(
        val ok: Boolean,
        val message: String,
        val commitId: String = "",
        val fileCount: Int = 0,
        val pushed: Boolean = false
    )

    data class CommitInfo(
        val id: String,
        val shortId: String,
        val message: String,
        val timeMillis: Long
    )

    /** 附加目录遍历统计：把被静默跳过的大文件 / 失败文件暴露到备份结果里 */
    private data class ExtraWalkStats(
        var files: Int = 0,
        var dirs: Int = 0,
        var oversized: Int = 0,
        var unreadable: Int = 0,
        val skippedNames: MutableList<String> = mutableListOf()
    )

    /**
     * 内置文书模板目录同步：直接遍历 [SettingsStore.docgenTemplateDir] 指向的目录
     * （默认 /sdcard/pylaw/mb），写入仓库 extra/template/ 固定槽位。
     *
     * App 已持有 MANAGE_EXTERNAL_STORAGE 全文件权限，这里用普通 File 遍历，
     * 不需要用户走 SAF 文件选择器手动选中并授权——这正是此前 pylaw 一直没能备份的根因。
     * 只备份不写回：restore 不会把 extra/template/ 写回设备目录。
     */
    private fun syncTemplateDir(context: Context, repoDir: File): ExtraSyncResult {
        val templateRoot = File(File(repoDir, GitBackupCore.EXTRA_DIR), GitBackupCore.TEMPLATE_SLOT)
        templateRoot.deleteRecursively()
        templateRoot.mkdirs()

        val path = SettingsStore.docgenTemplateDir(context).trim()
        val stats = ExtraWalkStats()
        val report: String
        when {
            !DocTemplateDir.hasAccess(context) -> {
                report = "文书模板目录：无「所有文件访问」权限，已跳过（请在系统设置开启）"
                stats.unreadable = 1
            }
            path.isBlank() -> {
                report = "文书模板目录：路径为空，已跳过"
                stats.unreadable = 1
            }
            else -> {
                val dir = File(path)
                if (!dir.exists() || !dir.isDirectory) {
                    report = "文书模板目录 $path：不存在或不是目录，已跳过"
                    stats.unreadable = 1
                } else {
                    val before = stats.files
                    walkTemplateDir(dir, templateRoot, "", stats)
                    report = "文书模板目录 $path：扫描 ${stats.files - before} 个文件" +
                        if (stats.dirs > 0) "（含 ${stats.dirs} 个子目录）" else ""
                }
            }
        }

        // 把模板目录诊断追加到同一份诊断文件，远程可一眼看到这块是否成功
        runCatching {
            val diag = File(File(repoDir, GitBackupCore.EXTRA_DIR), DIAGNOSTIC_FILE)
            diag.appendText("\n[内置模板目录] $report\n", Charsets.UTF_8)
        }

        // 无权限/路径不存在这类问题用 note 明确提示；正常情况只有统计信息
        val note = if (stats.files == 0 && (stats.unreadable > 0 || stats.oversized > 0)) report else ""
        return ExtraSyncResult(
            files = stats.files,
            oversized = stats.oversized,
            unreadable = if (note.isNotBlank()) 0 else stats.unreadable,
            sample = if (note.isNotBlank()) emptyList() else stats.skippedNames.take(3),
            dirReports = listOf(report),
            note = note
        )
    }

    /** 递归遍历模板目录（普通 File），相对路径清洗后写入 templateRoot，沿用 100MB 上限 */
    private fun walkTemplateDir(srcDir: File, destRoot: File, rel: String, stats: ExtraWalkStats) {
        val children = runCatching { srcDir.listFiles() }.getOrNull()
        if (children == null) {
            stats.unreadable++
            if (stats.skippedNames.size < 3) stats.skippedNames += "$rel/（目录读取失败）"
            return
        }
        children.forEach { child ->
            val childRel = if (rel.isEmpty()) child.name else "$rel/${child.name}"
            if (child.isDirectory) {
                stats.dirs++
                walkTemplateDir(child, destRoot, childRel, stats)
                return@forEach
            }
            val size = runCatching { child.length() }.getOrDefault(-1L)
            if (size > GitBackupCore.MAX_EXTRA_FILE_BYTES) {
                stats.oversized++
                if (stats.skippedNames.size < 3) stats.skippedNames += childRel
                return@forEach
            }
            val safe = GitBackupCore.sanitizeRelative(childRel)
            if (safe == null) {
                stats.unreadable++
                if (stats.skippedNames.size < 3) stats.skippedNames += childRel
                return@forEach
            }
            val dest = File(destRoot, safe)
            val ok = runCatching {
                dest.parentFile?.mkdirs()
                child.copyTo(dest, overwrite = true)
            }.isSuccess
            if (ok) stats.files++
            else {
                stats.unreadable++
                if (stats.skippedNames.size < 3) stats.skippedNames += childRel
            }
        }
    }

    /**
     * 附加目录同步结果。
     * [dirReports] 是每个目录的可读诊断（目录名 / 扫描到几层 / 文件数 / 跳过数），
     * 会一并写进仓库 extra/_diagnostic.txt 与备份结果，远程打不开时能直接看到根因。
     */
    data class ExtraSyncResult(
        val files: Int,
        val oversized: Int,
        val unreadable: Int,
        val sample: List<String>,
        val dirReports: List<String> = emptyList(),
        /** 目录本身的问题（无权限/不存在），直接展示给用户 */
        val note: String = ""
    ) {
        val skipped: Int get() = oversized + unreadable

        /** 拼进备份结果的一句话提示，没有问题时不返回内容 */
        fun notice(): String = buildString {
            if (note.isNotBlank()) append(note)
            if (oversized > 0) {
                if (isNotEmpty()) append("；")
                append("跳过 $oversized 个超 100MB 文件")
            }
            if (unreadable > 0) {
                if (isNotEmpty()) append("；")
                append("$unreadable 个文件无法读取")
            }
            if (sample.isNotEmpty()) append("（如：${sample.joinToString("、")}）")
        }
    }

    private fun credentials(config: GitBackupConfigStore.Config): CredentialsProvider {
        // GitHub 的 PAT 认证固定用 x-access-token 作用户名；Gitee 等填自己的用户名即可
        val user = config.username.ifBlank { "x-access-token" }
        return UsernamePasswordCredentialsProvider(user, config.token)
    }

    /**
     * 备份：确保本地仓库 → 拉取远程最新 → 同步数据文件 → commit → push。
     * 无变更时不产生空提交，但仍返回成功。
     */
    fun backup(context: Context, config: GitBackupConfigStore.Config): BackupOutcome {
        if (!config.ready) {
            return BackupOutcome(false, "请先填写仓库地址与访问令牌")
        }
        val repoDir = localRepoDir(context)
        var git: Git? = null
        try {
            git = ensureRepo(repoDir, config)

            // 远程可能已被另一台设备更新，先 rebase 拉取；失败不阻断（首次空仓库正常失败）
            runCatching {
                git!!.pull()
                    .setRemote("origin")
                    .setCredentialsProvider(credentials(config))
                    .setRebase(true)
                    .call()
            }

            val extraResult = syncExtraDirs(context, repoDir, config)
            // 【内置模板目录】直接 File 遍历 /sdcard/pylaw/mb（App 已有全文件权限），
            // 不再依赖用户走 SAF 手动授权；只备份不写回。
            val templateResult = syncTemplateDir(context, repoDir)
            val fileCount = syncWorkingTree(context, repoDir) + extraResult.files + templateResult.files
            val combinedNotice = buildString {
                if (extraResult.notice().isNotBlank()) append(extraResult.notice())
                if (templateResult.notice().isNotBlank()) {
                    if (isNotEmpty()) append("；")
                    append("模板目录：").append(templateResult.notice())
                }
            }
            val skipNotice = combinedNotice.let { if (it.isBlank()) "" else "；$it" }

            // 【关键】必须先 add 再 commit。JGit 的 Status 默认不含 untracked 文件，
            // 且 CommitCommand 只提交已暂存内容——漏掉 add 会导致新数据永远显示
            // "无变化"、从不提交也不推送（历史里只剩 clone 带下来的旧提交）。
            // 只暂存本 App 管理的目录，避免把 clone 带下来的其他文件一并提交。
            val patterns = arrayOf(
                GitBackupCore.DATA_DIR,
                GitBackupCore.PREFS_DIR,
                GitBackupCore.EXTRA_DIR
            )
            git.add().apply { patterns.forEach { addFilepattern(it) } }.call()
            // setUpdate 只处理已跟踪文件，用于暂存被删除的文件（普通 add 不会暂存删除）
            git.add().setUpdate(true).apply { patterns.forEach { addFilepattern(it) } }.call()

            val status = git.status().call()
            val added = status.added.size
            val changed = status.changed.size + status.modified.size
            val removed = status.removed.size + status.missing.size
            if (added + changed + removed == 0) {
                return BackupOutcome(
                    ok = true,
                    message = "数据无变化，无需提交（已同步 $fileCount 个文件，均与上次备份一致）$skipNotice",
                    fileCount = fileCount
                )
            }

            val commit = git.commit()
                .setMessage(GitBackupCore.commitMessage(GitBackupCore.stampOf(System.currentTimeMillis()), fileCount, added, changed, removed))
                .setAuthor(config.authorName, config.authorEmail)
                .setCommitter(config.authorName, config.authorEmail)
                .call()

            val branch = git.repository.branch?.takeIf { it.isNotBlank() } ?: config.branch
            git.push()
                .setRemote("origin")
                .setCredentialsProvider(credentials(config))
                .setRefSpecs(RefSpec("+refs/heads/$branch:refs/heads/$branch"))
                .call()

            return BackupOutcome(
                ok = true,
                message = "已提交并推送（$added 新增 / $changed 修改 / $removed 删除）$skipNotice",
                commitId = commit.name,
                fileCount = fileCount,
                pushed = true
            )
        } catch (e: Exception) {
            return BackupOutcome(false, GitBackupCore.redact(e.message ?: e.javaClass.simpleName, config.token))
        } finally {
            git?.close()
        }
    }

    /** 文书模板目录的当前状态，供 Git 备份页展示（是否可备份 / 路径 / 命中文件数） */
    data class TemplateDirStatus(
        val path: String,
        val hasAccess: Boolean,
        val exists: Boolean,
        val fileCount: Int,
        val overLimit: Int
    )

    /** 读取模板目录状态：路径 + 权限 + 文件数（仅统计展示，不写文件） */
    fun templateDirStatus(context: Context): TemplateDirStatus {
        val path = SettingsStore.docgenTemplateDir(context).trim()
        val access = DocTemplateDir.hasAccess(context)
        val dir = File(path)
        if (!access || !dir.exists() || !dir.isDirectory) {
            return TemplateDirStatus(path, access, dir.exists() && dir.isDirectory, 0, 0)
        }
        var files = 0
        var over = 0
        dir.walkTopDown().forEach { f ->
            if (f.isFile) {
                if (f.length() > GitBackupCore.MAX_EXTRA_FILE_BYTES) over++ else files++
            }
        }
        return TemplateDirStatus(path, true, true, files, over)
    }

    /**
     * 本地仓库实际绑定的 origin 地址（可能与配置里的不一致）。
     * 展示给用户核对，避免"填了 A 仓库却一直在推 B 仓库"而不自知。
     */
    fun localOrigin(context: Context): String {
        val gitDir = File(localRepoDir(context), ".git")
        if (!gitDir.exists()) return ""
        val repo = runCatching { FileRepositoryBuilder().setGitDir(gitDir).build() }.getOrNull()
            ?: return ""
        try {
            return repo.config.getString("remote", "origin", "url").orEmpty()
        } finally {
            repo.close()
        }
    }

    /** 本地提交历史（最多 50 条，最新在前） */
    fun history(context: Context): List<CommitInfo> {
        val repoDir = localRepoDir(context)
        if (!File(repoDir, ".git").exists()) return emptyList()
        val git = runCatching { Git.open(repoDir) }.getOrNull() ?: return emptyList()
        try {
            return git.log().call().take(50).map { c: RevCommit ->
                CommitInfo(
                    id = c.name,
                    shortId = c.name.take(7),
                    message = c.shortMessage,
                    timeMillis = c.commitTime * 1000L
                )
            }
        } catch (e: Exception) {
            return emptyList()
        } finally {
            git.close()
        }
    }

    /**
     * 把某个历史提交的数据文件恢复到应用目录（重启后生效）。
     * 只恢复仓库中存在的路径，不删除当前多出来的文件，避免误删用户新增数据。
     */
    fun restore(context: Context, commitId: String): Int {
        val repoDir = localRepoDir(context)
        val gitDir = File(repoDir, ".git")
        if (!gitDir.exists()) throw IllegalStateException("本地 Git 仓库尚未建立")

        val repo = FileRepositoryBuilder().setGitDir(gitDir).build()
        try {
            val commit = repo.parseCommit(ObjectId.fromString(commitId))
            val walk = TreeWalk(repo)
            walk.addTree(commit.tree)
            walk.isRecursive = true
            var count = 0
            try {
                while (walk.next()) {
                    val path = walk.pathString
                    if (!GitBackupCore.isAllowedPath(path)) continue
                    val dest = when {
                        path.startsWith("${GitBackupCore.DATA_DIR}/") ->
                            File(context.filesDir, path.removePrefix("${GitBackupCore.DATA_DIR}/"))
                        path.startsWith("${GitBackupCore.PREFS_DIR}/") -> {
                            val name = path.removePrefix("${GitBackupCore.PREFS_DIR}/")
                            if (name in EXCLUDED_PREFS) continue
                            File(prefsDir(context), name)
                        }
                        else -> continue
                    }
                    val bytes = repo.open(walk.getObjectId(0), Constants.OBJ_BLOB).bytes
                    dest.parentFile?.mkdirs()
                    dest.writeBytes(bytes)
                    count++
                }
            } finally {
                walk.close()
            }
            // 附加目录（系统文件选择器授权）单独恢复，写回用户选中的目录
            return count + restoreExtraDirs(context, repoDir, GitBackupConfigStore.load(context))
        } finally {
            repo.close()
        }
    }

    /**
     * 首次：远程有内容则 clone；空仓库/不可达则本地 init 并绑定 origin。
     *
     * 若本地仓库的 origin 与当前配置不一致（用户改过仓库地址），必须丢弃旧仓库重建——
     * 否则会继续往旧仓库推送，且提交历史里混杂着无关仓库的记录。
     */
    private fun ensureRepo(repoDir: File, config: GitBackupConfigStore.Config): Git {
        if (File(repoDir, ".git").exists()) {
            val existing = Git.open(repoDir)
            val origin = runCatching {
                existing.remoteList().call().firstOrNull { it.name == "origin" }
                    ?.urIs?.firstOrNull()?.toString()
            }.getOrNull()
            if (origin == config.repoUrl.trim()) return existing
            // 地址变了：关掉旧仓库并删除，避免推错仓库、历史串台
            existing.close()
            repoDir.deleteRecursively()
        }

        repoDir.mkdirs()
        return try {
            Git.cloneRepository()
                .setURI(config.repoUrl)
                .setDirectory(repoDir)
                .setCredentialsProvider(credentials(config))
                .call()
        } catch (e: Exception) {
            // 空仓库、首次推送前无法 clone 均属正常 → 退回本地 init
            repoDir.deleteRecursively()
            repoDir.mkdirs()
            val git = Git.init().setDirectory(repoDir).setInitialBranch(config.branch).call()
            git.remoteAdd().setName("origin").setUri(URIish(config.repoUrl)).call()
            git
        }
    }

    /**
     * 把当前数据同步到仓库工作区。先清空两个子目录，保证远程删除的文件在本地也能体现为删除。
     * 返回快照文件总数（是否有实际变更由 git.status 判断）。
     */
    private fun syncWorkingTree(context: Context, repoDir: File): Int {
        val dataDir = File(repoDir, GitBackupCore.DATA_DIR)
        val prefsDir = File(repoDir, GitBackupCore.PREFS_DIR)
        dataDir.deleteRecursively()
        prefsDir.deleteRecursively()
        dataDir.mkdirs()
        prefsDir.mkdirs()

        var count = 0
        context.filesDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.endsWith(".json")) {
                val path = "${GitBackupCore.DATA_DIR}/${f.name}"
                if (GitBackupCore.isAllowedPath(path)) {
                    f.copyTo(File(repoDir, path), overwrite = true)
                    count++
                }
            }
        }
        prefsDir(context).listFiles()?.forEach { f ->
            if (f.isFile && f.name.endsWith(".xml") && f.name !in EXCLUDED_PREFS) {
                val path = "${GitBackupCore.PREFS_DIR}/${f.name}"
                if (GitBackupCore.isAllowedPath(path)) {
                    f.copyTo(File(repoDir, path), overwrite = true)
                    count++
                }
            }
        }
        return count
    }

    // ==================== 附加目录（SAF 持久授权） ====================

    /** 检查 SAF tree URI 是否仍持有读/写持久授权（授权可能被用户在系统设置里撤销） */
    private fun hasPersistedPermission(
        resolver: ContentResolver,
        uri: Uri,
        write: Boolean
    ): Boolean = resolver.persistedUriPermissions.any { p ->
        p.uri == uri && p.isReadPermission && (!write || p.isWritePermission)
    }

    /**
     * 把用户选中的附加目录同步到仓库 extra/<id>/<目录名>/ 下。
     *
     * <id> 仍用哈希防止原始路径泄露与目录冲突；但必须再保留一层用户可读的目录名
     * （如 pylaw），否则远程仓库里只有一个 8 位哈希，用户根本认不出哪个是自己的文件夹。
     * 每次先清空 extra 根，保证远程删除的文件在 commit 中体现为删除。
     */
    private fun syncExtraDirs(
        context: Context,
        repoDir: File,
        config: GitBackupConfigStore.Config
    ): ExtraSyncResult {
        val extraRoot = File(repoDir, GitBackupCore.EXTRA_DIR)
        extraRoot.deleteRecursively()
        val resolver = context.contentResolver
        val stats = ExtraWalkStats()
        val reports = mutableListOf<String>()

        config.extraDirs.forEach { dir ->
            val treeUri = runCatching { Uri.parse(dir.uri) }.getOrNull()
            if (treeUri == null) {
                reports += "${dir.name}：URI 解析失败，已跳过"
                return@forEach
            }
            if (!hasPersistedPermission(resolver, treeUri, write = false)) {
                reports += "${dir.name}：持久授权已失效，请重新添加目录"
                return@forEach
            }
            // 用 DocumentFile 官方 API 打开 tree 根，避免手写 SAF 遍历在
            // documentId / 子项枚举上的各种兼容问题（pylaw 反复上传成空目录的根因）
            val root = DocumentFile.fromTreeUri(context, treeUri)
            if (root == null || !root.isDirectory) {
                reports += "${dir.name}：无法打开目录（DocumentFile.fromTreeUri 返回 null）"
                return@forEach
            }
            val hashDir = File(extraRoot, GitBackupCore.extraDirId(dir.uri))
            // 目录名拼进相对路径前缀：extra/<hash>/pylaw/<原相对路径...>
            val rootRel = GitBackupCore.sanitizeRelative(dir.name) ?: "附加目录"
            val before = stats.files
            val beforeDirs = stats.dirs

            walkDocumentTree(context, root, rootRel, stats) { rel, input ->
                val safeRel = GitBackupCore.sanitizeRelative(rel) ?: return@walkDocumentTree
                val dest = File(hashDir, safeRel)
                dest.parentFile?.mkdirs()
                input.use { src -> dest.outputStream().use { out -> src.copyTo(out) } }
            }
            reports += "${dir.name}：扫描 ${stats.dirs - beforeDirs} 个子目录 / ${stats.files - before} 个文件" +
                if (stats.skippedNames.isNotEmpty()) "；跳过 ${stats.oversized + stats.unreadable} 个" else ""
        }

        // 诊断报告写入仓库，远程打不开目录时能直接看到每个目录扫到了什么
        if (reports.isNotEmpty()) {
            val diag = File(extraRoot, DIAGNOSTIC_FILE)
            diag.writeText(
                buildString {
                    appendLine("附加目录备份诊断（每次备份自动覆盖）")
                    appendLine("生成时间：${GitBackupCore.stampOf(System.currentTimeMillis())}")
                    appendLine("说明：若某目录显示 0 个文件，通常是 SAF 授权失效或目录本身为空。")
                    appendLine()
                    reports.forEach { appendLine("- $it") }
                    if (stats.skippedNames.isNotEmpty()) {
                        appendLine()
                        appendLine("跳过的文件（最多 3 个示例）：")
                        stats.skippedNames.forEach { appendLine("  · $it") }
                    }
                },
                Charsets.UTF_8
            )
        }
        return ExtraSyncResult(stats.files, stats.oversized, stats.unreadable, stats.skippedNames.take(3), reports)
    }

    /**
     * 递归遍历 SAF 目录树（基于 androidx.documentfile.DocumentFile）。
     *
     * 为什么弃用手写 ContentResolver.query + buildChildDocumentsUriUsingTree：
     * 那套写法对 documentId 的拼接要求极为苛刻，某些手机 / 文件管理器下 query 直接返回空
     * 或子项 docId 无法再次用于 buildChildDocumentsUriUsingTree，结果就是只上传一个空目录名
     * （pylaw 反复出现的问题）。DocumentFile.listFiles() 由 AndroidX 维护，内部处理了这些兼容细节。
     */
    private fun walkDocumentTree(
        context: Context,
        dir: DocumentFile,
        rel: String,
        stats: ExtraWalkStats,
        onFile: (String, InputStream) -> Unit
    ) {
        val children = runCatching { dir.listFiles() }.getOrNull()
        if (children == null) {
            stats.unreadable++
            if (stats.skippedNames.size < 3) stats.skippedNames += "$rel/（目录读取失败）"
            return
        }
        children.forEach { child ->
            val name = child.name ?: return@forEach
            val childRel = "$rel/$name"
            if (child.isDirectory) {
                stats.dirs++
                walkDocumentTree(context, child, childRel, stats, onFile)
                return@forEach
            }
            val size = runCatching { child.length() }.getOrDefault(-1L)
            if (size > GitBackupCore.MAX_EXTRA_FILE_BYTES) {
                stats.oversized++
                if (stats.skippedNames.size < 3) stats.skippedNames += childRel
                return@forEach
            }
            val input = runCatching { context.contentResolver.openInputStream(child.uri) }.getOrNull()
            if (input == null) {
                stats.unreadable++
                if (stats.skippedNames.size < 3) stats.skippedNames += childRel
                return@forEach
            }
            input.use { onFile(childRel, it) }
            stats.files++
        }
    }

    /**
     * 从仓库 extra/<id>/<目录名>/ 恢复文件到用户选中的 SAF 目录（需写权限）。
     *
     * 兼容旧备份：若该 id 下没有「目录名」子目录（旧版直接把文件放在 <id>/ 根），
     * 则退回整个 <id>/ 作为源，保证升级前推的数据仍可回退。
     */
    private fun restoreExtraDirs(
        context: Context,
        repoDir: File,
        config: GitBackupConfigStore.Config
    ): Int {
        val extraRoot = File(repoDir, GitBackupCore.EXTRA_DIR)
        if (!extraRoot.exists()) return 0
        val resolver = context.contentResolver
        var count = 0
        config.extraDirs.forEach { dir ->
            val treeUri = runCatching { Uri.parse(dir.uri) }.getOrNull() ?: return@forEach
            if (!hasPersistedPermission(resolver, treeUri, write = true)) return@forEach
            val hashDir = File(extraRoot, GitBackupCore.extraDirId(dir.uri))
            if (!hashDir.exists()) return@forEach
            val namedDir = GitBackupCore.sanitizeRelative(dir.name)?.let { File(hashDir, it) }
            val srcDir = if (namedDir?.isDirectory == true) namedDir else hashDir
            val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                ?: return@forEach
            srcDir.walkTopDown().filter { it.isFile }.forEach { f ->
                val rel = f.relativeTo(srcDir).path.replace('\\', '/')
                if (GitBackupCore.sanitizeRelative(rel) == null) return@forEach
                val parts = rel.split('/')
                var parentDocId = rootDocId
                for (seg in parts.dropLast(1)) {
                    parentDocId = runCatching {
                        ensureDoc(resolver, treeUri, parentDocId, seg, directory = true)
                    }.getOrNull() ?: return@forEach
                }
                val docId = runCatching {
                    ensureDoc(resolver, treeUri, parentDocId, parts.last(), directory = false)
                }.getOrNull() ?: return@forEach
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                runCatching { resolver.openOutputStream(docUri) }.getOrNull()?.use { out ->
                    f.inputStream().use { it.copyTo(out) }
                    count++
                }
            }
        }
        return count
    }

    /** 在 SAF 目录中查找同名文档，不存在则创建；返回 documentId */
    private fun ensureDoc(
        resolver: ContentResolver,
        treeUri: Uri,
        parentDocId: String,
        name: String,
        directory: Boolean
    ): String? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        resolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            ),
            null, null, null
        )?.use { c ->
            val idxId = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val idxName = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            while (c.moveToNext()) {
                if (idxId >= 0 && idxName >= 0 && c.getString(idxName) == name) {
                    return c.getString(idxId)
                }
            }
        }
        val mime = if (directory) DocumentsContract.Document.MIME_TYPE_DIR else "application/octet-stream"
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
        return DocumentsContract.createDocument(resolver, parentUri, mime, name)
            ?.let { DocumentsContract.getDocumentId(it) }
    }
}
