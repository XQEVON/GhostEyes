package com.example.agent

import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

object Api {
    const val BASE_URL = "https://ghosteyes-green.vercel.app"
    private val http = OkHttpClient.Builder().readTimeout(java.time.Duration.ofSeconds(60)).build()

    /** key: личный ключ Gemini пользователя (у каждого свой лимит ИИ). Пусто: сервер берёт общий ключ, если это вам разрешено. */
    fun step(jwt: String, body: JSONObject, key: String = ""): JSONObject {
        val b = Request.Builder().url("$BASE_URL/agent/step")
            .header("Authorization", "Bearer $jwt")
        if (key.isNotBlank()) b.header("X-Gemini-Key", key.trim())
        val req = b.post(body.toString().toRequestBody("application/json".toMediaType())).build()
        http.newCall(req).execute().use {
            if (!it.isSuccessful) error("HTTP ${it.code}")
            return JSONObject(it.body!!.string())
        }
    }
}
