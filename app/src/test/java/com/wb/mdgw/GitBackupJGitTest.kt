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
}
