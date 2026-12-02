package com.example.agent

import org.json.JSONObject

fun statusIsFinal(s: String) =
    listOf("Готово", "Ошибка", "Остановлено", "Лимит", "Нет скриншота", "Ответ").any { s.startsWith(it) }

/** Короткий текст для «острова» и нижней панели */
fun statusText(s: String): String {
    if (s.startsWith("Ответ:")) return "✓ Ответ готов"
    if (s.startsWith("Готово")) return "✓ " + s.substringAfter(": ", "").ifBlank { "Готово" }
    if (statusIsFinal(s)) return "⚠ $s"
    val name = s.substringBefore(' '); val js = s.substringAfter(' ', "{}")
    return try {
        val a = JSONObject(js)
        when (name) {
            "tap", "tap_xy" -> "Нажимаю"
            "swipe" -> "Листаю"
            "type_text" -> "Пишу: ${a.optString("text")}"
            "open_app" -> "Открываю ${a.optString("name")}"
            "back" -> "Назад"
            "home" -> "Домой"
            "wait" -> "Жду…"
            "alarm" -> "Ставлю будильник"
            "timer" -> "Запускаю таймер"
            "torch" -> "Фонарик"
            "volume" -> "Громкость"
            "web_search" -> "Ищу в сети"
            "navigate" -> "Строю маршрут"
            "dial" -> "Открываю набор номера"
            "calc" -> "Считаю"
            "copy" -> "Копирую"
            "info" -> "Смотрю состояние телефона"
            "uninstall" -> "Удаляю ${a.optString("name")}"
            else -> s
        }
    } catch (e: Exception) { s }
}

/** Мысль ИИ (почему он так решил), если сервер её прислал */
fun statusDetail(s: String): String {
    val js = s.substringAfter(' ', "{}")
    return try { JSONObject(js).optString("thought").trim() } catch (e: Exception) { "" }
}

/** Строка для чата */
fun statusLine(s: String): String {
    if (s.startsWith("Ответ:")) return s.removePrefix("Ответ:").trim()
    val t = statusDetail(s)
    return statusText(s) + if (t.isEmpty()) "" else "\n— $t"
}
