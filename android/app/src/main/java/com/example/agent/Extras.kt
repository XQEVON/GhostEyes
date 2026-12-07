package com.example.agent

/** Точка расширения: призрак, плавающее окно и удалённое управление подключаются здесь (часть 3). */
object Extras {
    fun start(svc: AgentService) {}
    fun stop() {}
    fun state(svc: AgentService, working: Boolean, text: String) {}
}
