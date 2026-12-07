package com.example.agent

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import java.util.zip.ZipInputStream

/** Чтение документов: текстовые файлы (txt, md, csv, json, html, код), DOCX и PDF */
object Docs {
    class Doc(val name: String, val text: String?, val pdfB64: String?)

    private fun info(ctx: Context, uri: Uri): Pair<String, Long> {
        var name = "файл"
        var size = -1L
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) {
                name = it.getString(0) ?: name
                size = if (it.isNull(1)) -1L else it.getLong(1)
            }
        }
        return name to size
    }

    fun read(ctx: Context, uri: Uri): Doc? {
        try {
            val (name, size) = info(ctx, uri)
            val low = name.lowercase()
            val mime = ctx.contentResolver.getType(uri).orEmpty()
            if (size > 6_000_000) return Doc(name, "Файл слишком большой (больше 6 МБ)", null)
            val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            return when {
                mime.contains("pdf") || low.endsWith(".pdf") ->
                    if (bytes.size > 3_500_000) Doc(name, "PDF слишком большой (больше 3,5 МБ)", null)
                    else Doc(name, null, Base64.encodeToString(bytes, Base64.NO_WRAP))
                low.endsWith(".docx") -> Doc(name, docx(bytes), null)
                else -> {
                    val t = String(bytes, Charsets.UTF_8)
                    if (t.count { it == '\u0000' } > 20) Doc(name, "Этот тип файла прочитать не получилось", null)
                    else Doc(name, t.take(60000), null)
                }
            }
        } catch (e: Exception) {
            return null
        }
    }

    private fun docx(bytes: ByteArray): String {
        ZipInputStream(bytes.inputStream()).use { z ->
            var entry = z.nextEntry
            while (entry != null) {
                if (entry.name == "word/document.xml") {
                    val xml = String(z.readBytes(), Charsets.UTF_8)
                    return xml.replace("</w:p>", "\n").replace(Regex("<[^>]+>"), "")
                        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                        .replace("&quot;", "\"").replace("&apos;", "'").take(60000)
                }
                entry = z.nextEntry
            }
        }
        return "В файле нет текста"
    }
}
