package com.example.agent

import android.content.Context
import org.json.JSONArray

/** Долгая память: факты о пользователе. ИИ получает их с каждым запросом, можно править на вкладке «Инструменты». */
object Memory {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ghosteyes", Context.MODE_PRIVATE)

    fun all(ctx: Context): MutableList<String> {
        val arr = try { JSONArray(prefs(ctx).getString("memory", "[]")) } catch (e: Exception) { JSONArray() }
        return MutableList(arr.length()) { arr.getString(it) }
    }

    private fun save(ctx: Context, l: List<String>) {
        prefs(ctx).edit().putString("memory", JSONArray(l).toString()).apply()
    }

    fun add(ctx: Context, fact: String) {
        val f = fact.trim().take(200)
        if (f.isEmpty()) return
        val l = all(ctx)
        if (l.any { it.equals(f, true) }) return
        l.add(f)
        while (l.size > 50) l.removeAt(0)
        save(ctx, l)
    }

    fun remove(ctx: Context, i: Int) {
        val l = all(ctx)
        if (i in l.indices) { l.removeAt(i); save(ctx, l) }
    }

    fun clear(ctx: Context) = save(ctx, emptyList())

    fun json(ctx: Context): JSONArray = JSONArray(all(ctx))
}
