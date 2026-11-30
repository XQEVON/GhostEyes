package com.example.agent

import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

object Api {
    const val BASE_URL = "https://your-domain.ru"   // TODO: ваш адрес сервера
    private val http = OkHttpClient.Builder().readTimeout(java.time.Duration.ofSeconds(60)).build()

    fun step(jwt: String, body: JSONObject): JSONObject {
        val req = Request.Builder().url("$BASE_URL/agent/step")
            .header("Authorization", "Bearer $jwt")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        http.newCall(req).execute().use {
            if (!it.isSuccessful) error("HTTP ${it.code}")
            return JSONObject(it.body!!.string())
        }
    }
}
