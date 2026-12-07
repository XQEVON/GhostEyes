package com.example.agent

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

object Api {
    const val BASE_URL = "https://ghosteyes-green.vercel.app"
    private val http = OkHttpClient.Builder().readTimeout(java.time.Duration.ofSeconds(90)).build()
    private val slow = http.newBuilder()
        .readTimeout(java.time.Duration.ofSeconds(120))
        .callTimeout(java.time.Duration.ofSeconds(150)).build()

    private fun post(body: JSONObject, key: String): Request {
        val b = Request.Builder().url("$BASE_URL/agent/step")
        if (key.isNotBlank()) b.header("X-Gemini-Key", key.trim())
        return b.post(body.toString().toRequestBody("application/json".toMediaType())).build()
    }

    /** Регистрации нет. key: личный ключ Gemini пользователя, у каждого свой лимит ИИ. */
    fun step(body: JSONObject, key: String): JSONObject {
        http.newCall(post(body, key)).execute().use {
            if (!it.isSuccessful) error("HTTP ${it.code}")
            return JSONObject(it.body!!.string())
        }
    }

    /** Ответ ИИ потоком: onChunk вызывается, как только приходит новый кусок текста. */
    fun chat(body: JSONObject, key: String, onChunk: (String) -> Unit) {
        http.newCall(post(body, key)).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            val reader = java.io.InputStreamReader(r.body!!.byteStream(), Charsets.UTF_8)
            val cb = CharArray(2048)
            while (true) {
                val n = reader.read(cb)
                if (n < 0) break
                if (n > 0) onChunk(String(cb, 0, n))
            }
        }
    }

    /** ИИ пишет HTML-страницу по описанию; если передан base, правит существующую страницу */
    fun html(prompt: String, key: String, base: String = ""): String {
        val b = JSONObject().put("phase", "html").put("task", prompt)
        if (base.isNotBlank()) b.put("base", base)
        val r = step(b, key)
        val args = r.optJSONObject("args")
        val h = args?.optString("html").orEmpty()
        if (h.isBlank()) error(args?.optString("summary").orEmpty().ifBlank { "пустой ответ" })
        return h
    }

    /** Скачивает сгенерированную картинку (напрямую с телефона, поэтому лимит у каждого свой) */
    fun download(url: String): Bitmap? = try {
        slow.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) null
            else r.body?.bytes()?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        }
    } catch (e: Exception) { null }
}
