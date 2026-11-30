package com.example.agent

import org.json.JSONObject

fun statusIsFinal(s: String) =
    listOf("Готово", "Ошибка", "Остановлено", "Лимит", "Нет скриншота").any { s.startsWith(it) }

/** Короткий человеческий текст для «острова» */
fun statusText(s: String): String {
    if (s.startsWith("Готово")) return "✓ " + s.substringAfter(": ", "").ifBlank { "Готово" }
    if (statusIsFinal(s)) return "⚠ $s"
    val name = s.substringBefore(' '); val js = s.substringAfter(' ', "{}")
    return try {
        val a = JSONObject(js)
        when (name) {
            "tap" -> "Нажимаю"
            "swipe" -> "Листаю"
            "type_text" -> "Пишу: ${a.optString("text")}"
            "open_app" -> "Открываю ${a.optString("name")}"
            "back" -> "Назад"; "home" -> "Домой"; "wait" -> "Жду…"
            else -> s
        }
    } catch (e: Exception) { s }
}
