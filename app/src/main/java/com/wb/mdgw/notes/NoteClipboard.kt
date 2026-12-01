package com.wb.mdgw.notes

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.core.content.FileProvider

/** 便笺图片复制到剪贴板：base64 → 缓存文件 → FileProvider URI → ClipData.newUri */
object NoteClipboard {

    /**
     * 把便笺里的一张 base64 图片复制到系统剪贴板，供微信 / Word 等粘贴。
     * 返回是否成功。
     */
    fun copyImage(context: Context, dataUri: String, index: Int = 0): Boolean = runCatching {
        val file = NoteHtml.base64ToCacheFile(context, dataUri, index) ?: return false
        val uri = FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", file
        )
        val mime = when {
            dataUri.contains("image/png", ignoreCase = true) -> "image/png"
            dataUri.contains("image/webp", ignoreCase = true) -> "image/webp"
            else -> "image/jpeg"
        }
        val clip = ClipData.newUri(context.contentResolver, "便笺图片", uri)
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(clip)
        true
    }.getOrDefault(false)
}
