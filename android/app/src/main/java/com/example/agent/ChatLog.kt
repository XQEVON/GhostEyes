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
    class Msg(val mine: Boolean, var text: String, var image: Bitmap? = null) {
        var secs = 0f            // сколько ИИ думал над ответом
        var fb = 0               // 1 лайк, -1 дизлайк
        var reported = false     // на ответ пожаловались
        var status = false       // служебная строка («Нажимаю»…): не идёт в память чата
        var file: String? = null // имя прикреплённого документа
    }

    class Chat(val id: Long, var title: String = "Новый чат", val messages: MutableList<Msg> = mutableListOf())

    val chats = mutableListOf<Chat>()
    private var curId = 0L
    var running = false
        private set
    var listener: (() -> Unit)? = null              // перерисовать чат целиком
    var streamListener: ((Msg) -> Unit)? = null     // обновился текст одного сообщения (поток)
    @Volatile var appVisible = false                // окно приложения на экране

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

    fun add(mine: Boolean, text: String, image: Bitmap? = null): Msg {
        val ch = current()
        if (mine && ch.messages.none { it.mine }) ch.title = text.take(28)
        val m = Msg(mine, text, image)
        ch.messages += m
        while (ch.messages.size > 200) ch.messages.removeAt(0)
        // картинки занимают много памяти: храним только последние 6
        chats.flatMap { it.messages }.filter { it.image != null }.dropLast(6).forEach { it.image = null }
        listener?.invoke(); schedule()
        return m
    }

    /** Текст сообщения растёт по мере ответа ИИ */
    fun update(m: Msg, text: String) {
        m.text = text
        val l = streamListener
        if (l != null) l(m) else listener?.invoke()
        schedule()
    }

    fun finish(m: Msg, secs: Float) { m.secs = secs; listener?.invoke(); schedule() }

    fun touch() { listener?.invoke(); schedule() }

    fun lastAi(): Msg? = current().messages.lastOrNull { !it.mine }

    fun setRunning(r: Boolean) { running = r; listener?.invoke() }

    /** Память чата: последние сообщения для ИИ (без служебных строк) */
    fun history(n: Int = 12): JSONArray {
        val arr = JSONArray()
        current().messages.filter { !it.status && it.text.isNotBlank() }.takeLast(n).forEach {
            arr.put(JSONObject().put("m", it.mine).put("t", it.text.take(2000)))
        }
        return arr
    }

    private fun schedule() { h.removeCallbacks(saver); h.postDelayed(saver, 800) }

    private fun file() = File(appCtx!!.filesDir, "chats.json")

    private fun save() {
        try {
            val arr = JSONArray()
            chats.forEach { ch ->
                val ms = JSONArray()
                ch.messages.forEach { m ->
                    if (m.image == null || m.text.isNotBlank()) {
                        ms.put(JSONObject().put("m", m.mine).put("t", m.text).put("s", m.status)
                            .put("secs", m.secs.toDouble()).put("fb", m.fb).put("rep", m.reported))
                    }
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
                    val msg = Msg(m.getBoolean("m"), m.getString("t"))
                    msg.status = m.optBoolean("s", false)
                    msg.secs = m.optDouble("secs", 0.0).toFloat()
                    msg.fb = m.optInt("fb", 0)
                    msg.reported = m.optBoolean("rep", false)
                    ch.messages += msg
                }
                chats += ch
            }
            curId = chats.lastOrNull()?.id ?: 0L
        } catch (e: Exception) { }
    }
}
