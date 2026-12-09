package com.example.agent

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore

/** Файлы, которые ИИ присылает в чат: сохранить в «Загрузки» или переслать */
object Files {
    private fun mime(name: String) = when (name.substringAfterLast('.', "").lowercase()) {
        "html", "htm" -> "text/html"
        "csv" -> "text/csv"
        "json" -> "application/json"
        "xml" -> "text/xml"
        else -> "text/plain"
    }

    /** Сохраняет текстовый файл в Загрузки/GhostEyes (разрешений не нужно) */
    fun save(ctx: Context, name: String, text: String): Uri? = try {
        val v = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime(name))
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/GhostEyes")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)
        if (uri != null) ctx.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
        uri
    } catch (e: Exception) { null }

    fun share(ctx: Context, name: String, text: String): Boolean {
        val uri = save(ctx, name, text) ?: return false
        val i = Intent(Intent.ACTION_SEND).setType(mime(name)).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(i, "Поделиться файлом").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }
}
