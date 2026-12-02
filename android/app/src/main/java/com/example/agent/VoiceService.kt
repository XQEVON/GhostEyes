package com.example.agent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Голосовой режим: слушает фразу «Ghost Eyes», дальше речь -> текст -> агент. */
class VoiceService : Service() {
    companion object {
        var running = false
        private val WAKE = listOf("ghost eyes", "ghost eye", "ghosteyes", "гост айз", "гост айс",
            "гоуст айз", "гоуст айс", "гхост айз", "гостайз", "гостайс")
        private val STOP = listOf("стоп", "stop", "хватит", "отмена")
    }

    private var rec: SpeechRecognizer? = null
    private val h = Handler(Looper.getMainLooper())
    private var awaiting = false
    private val endAwait = Runnable { awaiting = false; AgentService.instance?.island?.idle() }

    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int) = START_STICKY

    override fun onCreate() {
        super.onCreate(); running = true
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("voice", "Голосовой режим", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "voice").setContentTitle("GhostEyes слушает")
            .setContentText("Скажи «Ghost Eyes» и команду")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now).setOngoing(true).build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        listen()
    }

    override fun onDestroy() {
        running = false; h.removeCallbacksAndMessages(null); rec?.destroy()
        AgentService.instance?.island?.idle(); super.onDestroy()
    }

    private fun listen() {
        if (!running) return
        rec?.destroy()
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            AgentService.instance?.island?.flash("Нет распознавания речи", 240, 3000); stopSelf(); return
        }
        rec = SpeechRecognizer.createSpeechRecognizer(this).also { r ->
            r.setRecognitionListener(object : RecognitionListener {
                override fun onResults(b: Bundle?) {
                    b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { handle(it) }
                    again(150)
                }
                override fun onError(e: Int) {
                    if (e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) { stopSelf(); return }
                    again(if (e == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1500 else 250)
                }
                override fun onReadyForSpeech(p: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(p: Float) {}
                override fun onBufferReceived(p: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(p: Bundle?) {}
                override fun onEvent(t: Int, p: Bundle?) {}
            })
            r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU"))
        }
    }

    private fun again(ms: Long) { h.postDelayed({ listen() }, ms) }

    private fun handle(text: String) {
        val svc = AgentService.instance ?: return
        val t = text.lowercase()
        if (svc.isRunning) {                       // пока агент работает — слушаем только «стоп»
            if (STOP.any { t.contains(it) }) svc.stop()
            return
        }
        if (awaiting) { h.removeCallbacks(endAwait); awaiting = false; runTask(text); return }
        val w = WAKE.firstOrNull { t.contains(it) } ?: return
        val rest = text.substring(t.indexOf(w) + w.length).trim(' ', ',', '.', '!')
        if (rest.length >= 3) runTask(rest)        // «Ghost Eyes, открой Телеграм…» одной фразой
        else {                                     // просто «Ghost Eyes» — ждём команду
            awaiting = true
            svc.island?.set("🎙 Слушаю…", 220, pulsing = true)
            h.postDelayed(endAwait, 8000)
        }
    }

    private fun runTask(task: String) {
        val svc = AgentService.instance ?: return
        val jwt = getSharedPreferences("ghosteyes", MODE_PRIVATE).getString("jwt", null)
        if (jwt == null) { svc.island?.flash("Войди в GhostEyes", 220, 3000); return }
        svc.run(task, jwt, voice = true)
    }
}
