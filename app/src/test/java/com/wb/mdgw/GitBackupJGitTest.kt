package com.wb.mdgw

import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.storage.file.FileRepositoryBuilder
import org.eclipse.jgit.treewalk.TreeWalk
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * 用本地临时仓库验证 GitBackupManager 依赖的 JGit API 链路，
 * 不涉及网络与 Android Context（远程 push 需用户真实凭据，无法在此自动验证）。
 */
class GitBackupJGitTest {

    @Test
    fun `init add commit log and tree restore work`() {
        val dir = File.createTempFile("gitbackup_test", "").apply {
            delete()
            mkdirs()
        }
        try {
            val git = Git.init().setDirectory(dir).setInitialBranch("main").call()
            assertEquals("main", git.repository.branch)

            val dataDir = File(dir, GitBackupCore.DATA_DIR).apply { mkdirs() }
            val file = File(dataDir, "prompts.json")
            file.writeText("{\"version\":1}", Charsets.UTF_8)

            git.add().addFilepattern(".").call()
            val first = git.commit()
                .setMessage(GitBackupCore.commitMessage("2026-12-05 08:30", 1, 1, 0, 0))
                .setAuthor("tester", "test@local")
                .setCommitter("tester", "test@local")
                .call()

            file.writeText("{\"version\":2}", Charsets.UTF_8)
            git.add().addFilepattern(".").call()
            git.commit()
                .setMessage(GitBackupCore.commitMessage("2026-12-05 08:40", 1, 0, 1, 0))
                .setAuthor("tester", "test@local")
                .setCommitter("tester", "test@local")
                .call()

            val log = git.log().call().toList()
            assertEquals(2, log.size)
            assertTrue(log[0].shortMessage.contains("08:40"))

            val repo = FileRepositoryBuilder().setGitDir(File(dir, ".git")).build()
            val commit = repo.parseCommit(repo.resolve(first.name))
            val walk = TreeWalk(repo)
            walk.addTree(commit.tree)
            walk.isRecursive = true
            var restored: ByteArray? = null
            try {
                while (walk.next()) {
                    if (walk.pathString == "data/prompts.json") {
                        restored = repo.open(walk.getObjectId(0), Constants.OBJ_BLOB).bytes
                    }
                }
            } finally {
                walk.close()
            }
            assertEquals("{\"version\":1}", restored?.toString(Charsets.UTF_8))
            repo.close()
            git.close()
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * 回归测试：JGit 的 Status 默认不包含未跟踪文件，且 CommitCommand 只提交已暂存内容。
     * 这正是「已填入 0 项 / 数据无变化」类问题的根源——新写入 data/ 的文件必须先 add。
     */
    @Test
    fun `untracked data files need add before status and commit`() {
        val dir = File.createTempFile("gitbackup_add_test", "").apply { delete(); mkdirs() }
        try {
            val git = Git.init().setDirectory(dir).setInitialBranch("main").call()
            val dataDir = File(dir, GitBackupCore.DATA_DIR).apply { mkdirs() }
            val file = File(dataDir, "prompts.json")
            file.writeText("{\"v\":1}", Charsets.UTF_8)

            // 未 add：status 看不到新增文件 → 若据此判断就会误报"数据无变化"
            val before = git.status().call()
            assertEquals(0, before.added.size + before.changed.size + before.modified.size)

            // 按生产代码的方式只暂存受管目录
            val patterns = arrayOf(GitBackupCore.DATA_DIR, GitBackupCore.PREFS_DIR, GitBackupCore.EXTRA_DIR)
            git.add().apply { patterns.forEach { addFilepattern(it) } }.call()
            git.add().setUpdate(true).apply { patterns.forEach { addFilepattern(it) } }.call()

            val after = git.status().call()
            assertEquals(1, after.added.size)
            assertTrue(after.added.contains("data/prompts.json"))

            git.commit()
                .setMessage(GitBackupCore.commitMessage("2026-12-05 16:30", 1, 1, 0, 0))
                .setAuthor("tester", "test@local")
                .setCommitter("tester", "test@local")
                .call()
            assertEquals(1, git.log().call().count())

            // 删除文件后，普通 add 不暂存删除，setUpdate 才生效
            file.delete()
            val afterDel = git.status().call()
            assertEquals(0, afterDel.added.size + afterDel.changed.size + afterDel.modified.size)
            git.add().setUpdate(true).apply { patterns.forEach { addFilepattern(it) } }.call()
            val stagedDel = git.status().call()
            assertTrue(stagedDel.removed.isNotEmpty() || stagedDel.missing.isNotEmpty())

            git.close()
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * 回归测试：附加目录 extra/<id>/ 下的文件（含子目录）必须能被 addFilepattern("extra") 递归暂存。
     * 用户反馈「pylaw 文件夹推送后远程看不到」，先确认 JGit 链路是否真的把嵌套文件加进去了。
     */
    @Test
    fun `extra nested files are staged by add pattern`() {
        val dir = File.createTempFile("gitbackup_extra_test", "").apply { delete(); mkdirs() }
        try {
            val git = Git.init().setDirectory(dir).setInitialBranch("main").call()
            val extra = File(dir, GitBackupCore.EXTRA_DIR).apply { mkdirs() }
            val id = "81bc647a"
            val top = File(extra, "$id/pylaw.txt").apply { parentFile.mkdirs(); writeText("top") }
            val nested = File(extra, "$id/pylaw/子目录/a.txt").apply { parentFile.mkdirs(); writeText("nested") }

            git.add().apply {
                arrayOf(GitBackupCore.DATA_DIR, GitBackupCore.PREFS_DIR, GitBackupCore.EXTRA_DIR)
                    .forEach { addFilepattern(it) }
            }.call()
            val status = git.status().call()
            assertTrue("顶层附加文件应被暂存：${status.added}", status.added.contains("extra/$id/pylaw.txt"))
            assertTrue(
                "子目录附加文件应被递归暂存：${status.added}",
                status.added.contains("extra/$id/pylaw/子目录/a.txt")
            )

            git.commit()
                .setMessage(GitBackupCore.commitMessage("2026-12-05 17:10", 2, 2, 0, 0))
                .setAuthor("tester", "test@local")
                .setCommitter("tester", "test@local")
                .call()

            // 提交树里必须真实存在这两个路径
            val repo = FileRepositoryBuilder().setGitDir(File(dir, ".git")).build()
            val commit = repo.parseCommit(repo.resolve("HEAD"))
            val paths = mutableSetOf<String>()
            val walk = TreeWalk(repo).apply { addTree(commit.tree); isRecursive = true }
            try {
                while (walk.next()) paths += walk.pathString
            } finally {
                walk.close()
            }
            assertTrue("提交树缺少 $top", "extra/$id/pylaw.txt" in paths)
            assertTrue("提交树缺少 $nested", "extra/$id/pylaw/子目录/a.txt" in paths)
            repo.close()
            git.close()
        } finally {
            dir.deleteRecursively()
        }
    }
}
