package com.example.agent

/** Общая история чата: пишут и приложение, и служба (даже когда окно приложения закрыто). */
object ChatLog {
    val messages = mutableListOf<Pair<Boolean, String>>()   // (от пользователя?, текст)
    var running = false
        private set
    var listener: (() -> Unit)? = null

    fun add(mine: Boolean, text: String) {
        messages += mine to text
        while (messages.size > 200) messages.removeAt(0)
        listener?.invoke()
    }

    fun setRunning(r: Boolean) { running = r; listener?.invoke() }
}
