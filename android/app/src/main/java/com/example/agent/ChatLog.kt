package com.example.agent

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Чаты: несколько штук, хранятся на телефоне (текст). Пишут и приложение, и служба. */
object ChatLog {
    class Msg(val mine: Boolean, val text: String, var image: Bitmap? = null)
    class Chat(val id: Long, var title: String = "Новый чат", val messages: MutableList<Msg> = mutableListOf())

    val chats = mutableListOf<Chat>()
    private var curId = 0L
    var running = false
        private set
    var listener: (() -> Unit)? = null

    private var appCtx: Context? = null
    private val h = Handler(Looper.getMainLooper())
    private val saver = Runnable { save() }

    fun init(c: Context) {
        if (appCtx != null) return
        appCtx = c.applicationContext
        load()
    }

    fun current(): Chat {
        chats.firstOrNull { it.id == curId }?.let { return it }
        return newChat(false)
    }

    val messages: MutableList<Msg> get() = current().messages

    fun newChat(notify: Boolean = true): Chat {
        val ch = Chat(System.currentTimeMillis())
        chats += ch; curId = ch.id
        if (notify) { listener?.invoke(); schedule() }
        return ch
    }

    fun open(id: Long) {
        if (chats.any { it.id == id }) { curId = id; listener?.invoke(); schedule() }
    }

    fun delete(id: Long) {
        chats.removeAll { it.id == id }
        if (curId == id) curId = chats.lastOrNull()?.id ?: 0L
        listener?.invoke(); schedule()
    }

    fun add(mine: Boolean, text: String, image: Bitmap? = null) {
        val ch = current()
        if (mine && ch.messages.none { it.mine }) ch.title = text.take(28)
        ch.messages += Msg(mine, text, image)
        while (ch.messages.size > 200) ch.messages.removeAt(0)
        // картинки занимают много памяти: храним только последние 6
        chats.flatMap { it.messages }.filter { it.image != null }.dropLast(6).forEach { it.image = null }
        listener?.invoke(); schedule()
    }

    fun setRunning(r: Boolean) { running = r; listener?.invoke() }

    private fun schedule() { h.removeCallbacks(saver); h.postDelayed(saver, 800) }

    private fun file() = File(appCtx!!.filesDir, "chats.json")

    private fun save() {
        try {
            val arr = JSONArray()
            chats.forEach { ch ->
                val ms = JSONArray()
                ch.messages.forEach { m ->
                    if (m.image == null || m.text.isNotBlank()) ms.put(JSONObject().put("m", m.mine).put("t", m.text))
                }
                arr.put(JSONObject().put("id", ch.id).put("title", ch.title).put("msgs", ms))
            }
            file().writeText(arr.toString())
        } catch (e: Exception) { }
    }

    private fun load() {
        try {
            val f = file()
            if (!f.exists()) return
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val ch = Chat(o.getLong("id"), o.optString("title", "Чат"))
                val ms = o.getJSONArray("msgs")
                for (j in 0 until ms.length()) {
                    val m = ms.getJSONObject(j)
                    ch.messages += Msg(m.getBoolean("m"), m.getString("t"))
                }
                chats += ch
            }
            curId = chats.lastOrNull()?.id ?: 0L
        } catch (e: Exception) { }
    }
}
