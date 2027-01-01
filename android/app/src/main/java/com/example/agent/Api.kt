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

    /** Какую модель сервер выбрал в последний раз */
    @Volatile var lastModel = ""

    /** В заголовках допустимы только обычные символы */
    private fun clean(s: String) = s.filter { it.code in 33..126 }

    private fun post(body: JSONObject, key: String): Request {
        val b = Request.Builder().url("$BASE_URL/agent/step")
        val c = Ai.ctx()
        if (c != null) {
            val p = Ai.provider(c)
            b.header("X-Provider", p)
            val m = clean(Ai.model(c))              // пусто: модель выберет сервер
            if (m.isNotEmpty()) b.header("X-Model", m)
            b.header("X-Tier", Ai.tier(c))
            if (p == "custom") b.header("X-Base-Url", clean(Ai.base(c)))
        }
        if (key.isNotBlank()) b.header("X-Api-Key", clean(key))
        return b.post(body.toString().toRequestBody("application/json".toMediaType())).build()
    }

    /** Регистрации нет. key: личный ключ выбранного ИИ-сервиса, у каждого свой лимит. */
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
            lastModel = r.header("X-Used-Model").orEmpty()
            val reader = java.io.InputStreamReader(r.body!!.byteStream(), Charsets.UTF_8)
            val cb = CharArray(2048)
            while (true) {
                val n = reader.read(cb)
                if (n < 0) break
                if (n > 0) onChunk(String(cb, 0, n))
            }
        }
    }

    /** Проверка ключа и модели: короткий запрос, возвращает понятный результат */
    fun test(): String = try {
        val c = Ai.ctx() ?: error("нет контекста")
        val sb = StringBuilder()
        chat(JSONObject().put("phase", "chat").put("task", "Ответь одним словом: работает"), Ai.key(c)) { sb.append(it) }
        val t = sb.toString()
        if (t.startsWith("\u0001ERR")) "Ошибка: " + t.removePrefix("\u0001ERR").trim()
        else "✓ Работает" + (if (lastModel.isNotBlank()) " (модель: $lastModel)" else "") + ". Ответ ИИ: " + t.replace(Regex("^\\s*\\[CHAT]\\s*"), "").trim().take(60)
    } catch (e: Exception) { "Ошибка: " + (e.message ?: "нет связи") }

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
