package com.example.agent

import android.app.Application
import android.content.Context

/** Выбор ИИ-сервиса: ключи, модели и адреса хранятся на телефоне отдельно для каждого сервиса */
object Ai {
    class Preset(val id: String, val title: String, val model: String, val hint: String, val note: String)

    val presets = listOf(
        Preset("gemini", "Google Gemini (бесплатно)", "gemini-3.5-flash-lite",
            "Ключ: aistudio.google.com → Get API key",
            "Бесплатно, без карты. Лимит общий на все запросы вашего проекта. Понимает картинки и PDF."),
        Preset("groq", "Groq (бесплатно, очень быстро)", "meta-llama/llama-4-scout-17b-16e-instruct",
            "Ключ: console.groq.com → API Keys",
            "Бесплатно, без карты, примерно 30 запросов в минуту. Картинки (экран) понимает только Llama 4 Scout; модели gpt-oss экран не видят."),
        Preset("openrouter", "OpenRouter (много моделей)", "openrouter/free",
            "Ключ: openrouter.ai → Keys",
            "Модель openrouter/free сама выбирает бесплатную. У бесплатных строгие лимиты. Платные модели других компаний тоже доступны: впишите их название в поле «Модель»."),
        Preset("anthropic", "Anthropic Claude (платно, самый сильный)", "claude-haiku-5-5",
            "Ключ: console.anthropic.com → API keys",
            "Платно, нужен баланс на счёте. claude-haiku-5-5: быстро и дёшево, claude-sonnet-5-6: умнее, claude-opus-5-6: сильнее всех. Лучший выбор для сложного управления телефоном."),
        Preset("openai", "OpenAI (платно)", "gpt-5.4-mini",
            "Ключ: platform.openai.com → API keys",
            "Платно. gpt-5.4-mini и gpt-5.4-nano понимают картинки и подходят для управления телефоном."),
        Preset("custom", "Свой сервис (OpenAI-совместимый)", "",
            "Нужны адрес вида https://…/v1, ключ и название модели",
            "Подходит DeepSeek, Mistral, Together и любые сервисы с таким же интерфейсом, как у OpenAI.")
    )

    val tiers = listOf("fast" to "Быстро и дёшево", "smart" to "Умнее", "max" to "Максимум качества")

    fun hasTiers(p: String) = p == "anthropic" || p == "openai" || p == "gemini"

    /** Что стоит за уровнем качества (модель подбирается сама, при отсутствии берётся следующая подходящая) */
    fun tierNote(p: String, t: String): String = when (p) {
        "anthropic" -> when (t) { "smart" -> "Claude Sonnet 5.6: умнее, но дороже"; "max" -> "Claude Opus 5.6: самый сильный, дорого и медленнее"; else -> "Claude Haiku 5.5: быстро и дёшево" }
        "openai" -> when (t) { "fast" -> "GPT-5.4 mini: быстро и дёшево"; else -> "GPT-5.4: умнее, но дороже" }
        "gemini" -> when (t) { "smart" -> "Gemini Flash: умнее, лимиты строже"; "max" -> "Новейший Gemini Flash из доступных вашему ключу"; else -> "Gemini Flash-Lite: бесплатно и быстро" }
        else -> ""
    }

    /** Сервис определяется по началу ключа: вставил ключ, и выбирать ничего не нужно */
    fun detect(key: String): String? = when {
        key.startsWith("sk-ant-") -> "anthropic"
        key.startsWith("sk-or-") -> "openrouter"
        key.startsWith("AIza") -> "gemini"
        key.startsWith("gsk_") -> "groq"
        key.startsWith("sk-") -> "openai"
        else -> null
    }

    fun preset(id: String) = presets.firstOrNull { it.id == id } ?: presets[0]

    /** Контекст приложения: служба и экран пользуются одними настройками */
    @Volatile var app: Context? = null

    fun ctx(): Context? {
        app?.let { return it }
        return try {
            val a = Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null) as? Application
            app = a; a
        } catch (e: Exception) { null }
    }

    private fun sp(c: Context) = c.getSharedPreferences("ghosteyes", Context.MODE_PRIVATE)

    fun provider(c: Context): String = sp(c).getString("provider", "gemini") ?: "gemini"

    fun key(c: Context, p: String = provider(c)): String {
        val s = sp(c)
        s.getString("key_$p", null)?.let { return it }
        return if (p == "gemini") s.getString("gemkey", "").orEmpty() else ""
    }

    /** Модель, вписанная вручную («Дополнительно»). Если пусто, сервер выбирает модель сам. */
    fun model(c: Context, p: String = provider(c)): String = sp(c).getString("model_$p", "").orEmpty()

    fun tier(c: Context): String = sp(c).getString("tier", "fast") ?: "fast"

    fun setTier(c: Context, t: String) { sp(c).edit().putString("tier", t).apply() }

    fun base(c: Context): String = sp(c).getString("base", "").orEmpty()

    fun setKey(c: Context, p: String, k: String) {
        val e = sp(c).edit().putString("key_$p", k)
        if (p == provider(c)) e.putString("gemkey", k)     // «gemkey» всегда хранит ключ выбранного сервиса
        e.apply()
    }

    fun setModel(c: Context, p: String, m: String) { sp(c).edit().putString("model_$p", m).apply() }

    fun setBase(c: Context, b: String) { sp(c).edit().putString("base", b).apply() }

    /** Переключает сервис; прежний ключ запоминается, ключ нового подставляется в работу */
    fun setProvider(c: Context, p: String) {
        val s = sp(c)
        val cur = provider(c)
        if (s.getString("key_$cur", null) == null) s.edit().putString("key_$cur", s.getString("gemkey", "").orEmpty()).apply()
        s.edit().putString("provider", p).putString("gemkey", key(c, p)).apply()
    }
}
