package com.example.agent

import kotlin.math.abs

/** Умный поиск приложения по названию: регистр, опечатки, лишние буквы, русская/английская запись. */
object AppMatch {
    class Hit(val label: String, val pkg: String, val score: Double)

    private val TR = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "e", 'ж' to "zh",
        'з' to "z", 'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n", 'о' to "o",
        'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "h", 'ц' to "ts",
        'ч' to "ch", 'ш' to "sh", 'щ' to "sch", 'ъ' to "", 'ы' to "y", 'ь' to "", 'э' to "e", 'ю' to "yu", 'я' to "ya"
    )

    /** Синонимы (в уже нормализованном, латинском виде) */
    private val GROUPS = listOf(
        listOf("whatsapp", "vatsap", "votsap", "vatsup", "vacap"),
        listOf("youtube", "yutub", "yutube"),
        listOf("vk", "vkontakte"),
        listOf("instagram", "instagramm"),
        listOf("telegram", "telegramm", "tg"),
        listOf("settings", "nastroyki"),
        listOf("camera", "kamera"),
        listOf("gallery", "galereya", "photos", "foto"),
        listOf("phone", "telefon", "dialer"),
        listOf("calculator", "kalkulyator"),
        listOf("clock", "chasy", "alarm", "budilnik"),
        listOf("messages", "soobscheniya", "sms"),
        listOf("contacts", "kontakty"),
        listOf("chrome", "hrom"),
        listOf("playmarket", "googleplay", "playstore"),
        listOf("music", "muzyka"),
        listOf("maps", "karty"),
        listOf("files", "fayly"),
        listOf("notes", "zametki"),
        listOf("calendar", "kalendar")
    )

    fun norm(s: String): String {
        val sb = StringBuilder()
        for (ch in s.lowercase()) {
            val t = TR[ch]
            if (t != null) sb.append(t) else if (ch.isLetterOrDigit()) sb.append(ch)
        }
        return sb.toString()
    }

    /** apps: список пар (название, пакет). Результат отсортирован от самого похожего. */
    fun best(query: String, apps: List<Pair<String, String>>): List<Hit> {
        val q0 = norm(query)
        if (q0.isEmpty()) return emptyList()
        val qs = (listOf(q0) + (GROUPS.firstOrNull { g -> g.any { it == q0 } } ?: emptyList())).distinct()
        return apps.map { (label, pkg) ->
            val l = norm(label)
            val p = norm(pkg)
            val s = qs.maxOf { q -> maxOf(score(q, l), if (q.length >= 4 && p.contains(q)) 0.75 else 0.0) }
            Hit(label, pkg, s)
        }.sortedByDescending { it.score }
    }

    private fun score(q: String, t: String): Double {
        if (t.isEmpty() || q.isEmpty()) return 0.0
        if (q == t) return 1.0
        if (q.length >= 3 && t.length >= 3 && (t.contains(q) || q.contains(t)))
            return (0.9 - 0.01 * abs(q.length - t.length)).coerceAtLeast(0.62)
        val d = lev(q, t)
        return 0.8 * (1.0 - d.toDouble() / maxOf(q.length, t.length))
    }

    private fun lev(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            prev = cur
        }
        return prev[b.length]
    }
}
