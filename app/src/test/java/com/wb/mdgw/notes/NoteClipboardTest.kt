package com.wb.mdgw.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 便笺图片提取：复制入口依赖此函数识别便笺里全部 base64 图片 */
class NoteClipboardTest {

    @Test
    fun `extractImages finds single jpeg`() {
        val html = """<p>合同</p><img src="data:image/jpeg;base64,AAAABBBB" style="width:100px">"""
        val images = NoteHtml.extractImages(html)
        assertEquals(1, images.size)
        assertEquals("data:image/jpeg;base64,AAAABBBB", images[0])
    }

    @Test
    fun `extractImages finds multiple in order`() {
        val html = """<img src="data:image/png;base64,ONE"><div>x</div><img src="data:image/jpeg;base64,TWO">"""
        val images = NoteHtml.extractImages(html)
        assertEquals(2, images.size)
        assertEquals("data:image/png;base64,ONE", images[0])
        assertEquals("data:image/jpeg;base64,TWO", images[1])
    }

    @Test
    fun `extractImages ignores external urls and returns empty`() {
        assertEquals(0, NoteHtml.extractImages("""<p>无图</p><img src="https://x.com/a.jpg">""").size)
        assertEquals(0, NoteHtml.extractImages("").size)
        assertTrue(NoteHtml.extractImages("""<img src="data:image/jpeg;base64,AAA">""").isNotEmpty())
    }

    @Test
    fun `hasImage consistent with extractImages`() {
        val html = """<p>x</p><img src="data:image/jpeg;base64,AAA">"""
        assertTrue(NoteHtml.hasImage(html))
        assertEquals(1, NoteHtml.extractImages(html).size)
    }
}
