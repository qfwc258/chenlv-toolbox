package com.wb.mdgw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 全局默认输出目录的路径校验（纯 JVM 逻辑，不依赖 Android 运行时）。 */
class FileUtilsOutputDirTest {

    @Test
    fun blankMeansRestoreDefault() {
        assertEquals("", FileUtils.normalizeOutputDir(""))
        assertEquals("", FileUtils.normalizeOutputDir("   "))
        assertEquals("", FileUtils.normalizeOutputDir("/"))
    }

    @Test
    fun acceptsExternalStorageAbsolutePaths() {
        assertEquals("/sdcard/pylaw/输出", FileUtils.normalizeOutputDir("/sdcard/pylaw/输出/"))
        assertEquals(
            "/storage/emulated/0/Download/陈律文档",
            FileUtils.normalizeOutputDir("  /storage/emulated/0/Download/陈律文档  ")
        )
        assertEquals("/mnt/sdcard/out", FileUtils.normalizeOutputDir("/mnt/sdcard/out"))
        assertEquals("/storage/1234-ABCD/doc", FileUtils.normalizeOutputDir("/storage/1234-ABCD/doc"))
        assertEquals("/sdcard", FileUtils.normalizeOutputDir("/sdcard/"))
    }

    @Test
    fun rejectsRelativeAndNonExternalPaths() {
        assertNull(FileUtils.normalizeOutputDir("pylaw/输出"))
        assertNull(FileUtils.normalizeOutputDir("./输出"))
        assertNull(FileUtils.normalizeOutputDir("/data/data/com.wb.mdgw/files"))
        assertNull(FileUtils.normalizeOutputDir("/system/etc"))
        assertNull(FileUtils.normalizeOutputDir("/sdcard/../data"))
        assertNull(FileUtils.normalizeOutputDir("/storage/emulated/0/../../data"))
        assertNull(FileUtils.normalizeOutputDir("/sdcard/a:b"))
        assertNull(FileUtils.normalizeOutputDir("/sdcard/a?b"))
    }
}
