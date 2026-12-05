package com.wb.mdgw

import android.content.Context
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

/**
 * Git 备份：把应用数据以标准 git 仓库形式提交并推送到远程私有仓库。
 *
 * 数据范围与 zip 备份一致：filesDir 根 .json + filesDir 下共享配置目录的 .xml。
 * 仓库根目录下分 data/ 与 prefs/ 两个子目录，与 [BackupCore] 的路径规范一致。
 *
 * 所有网络操作都必须由调用方放到后台线程执行（UI 侧用 Dispatchers.IO）。
 */
object GitBackupManager {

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

            val fileCount = syncWorkingTree(context, repoDir)

            val status = git.status().call()
            val added = status.added.size
            val changed = status.changed.size + status.modified.size
            val removed = status.removed.size + status.missing.size
            if (added + changed + removed == 0) {
                return BackupOutcome(true, "数据无变化，无需提交", fileCount = fileCount)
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
                message = "已提交并推送（$added 新增 / $changed 修改 / $removed 删除）",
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
            return count
        } finally {
            repo.close()
        }
    }

    /** 首次：远程有内容则 clone；空仓库/不可达则本地 init 并绑定 origin */
    private fun ensureRepo(repoDir: File, config: GitBackupConfigStore.Config): Git {
        if (File(repoDir, ".git").exists()) return Git.open(repoDir)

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
}
