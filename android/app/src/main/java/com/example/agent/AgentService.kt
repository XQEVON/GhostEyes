package com.example.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.util.Base64
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.coroutines.resume

class AgentService : AccessibilityService() {
    companion object {
        var instance: AgentService? = null
        const val MAX_STEPS = 30
        // Код-уровень: банки не трогаем, что бы ни сказала модель
        val DENY = setOf("ru.sberbankmobile", "com.idamob.tinkoff.android", "ru.vtb24.mobilebanking.android",
            "ru.alfabank.mobile.android", "ru.raiffeisen.mobile.new", "ru.yandex.bank", "ru.gazprombank.android.mobilebank")
        fun isBanking(pkg: String?) = pkg != null && (pkg in DENY || pkg.contains("bank", true))
        // Явные команды для телефона: ответ чата не нужен, сразу к делу (быстрее на один запрос к ИИ)
        private val PHONE_RE = Regex("^\\s*(открой|запусти|включи|выключи|отправь|позвони|набери|поставь|удали|зайди|перейди|нажми)(\\s|$)", RegexOption.IGNORE_CASE)
    }

    /** Элемент экрана, который видит ИИ */
    private class El(val id: Int, val label: String, val kind: String,
                     val node: AccessibilityNodeInfo, val cx: Float, val cy: Float)

    /** Результат первого запроса к ИИ: ответить в чате, нарисовать картинку или управлять телефоном */
    private sealed class ChatOut {
        object Phone : ChatOut()
        class Done(val msg: ChatLog.Msg?, val text: String, val facts: List<String>) : ChatOut()
        class Image(val prompt: String, val caption: String) : ChatOut()
        class Fail(val msg: String) : ChatOut()
    }

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob() + CoroutineExceptionHandler { _, e ->
        island?.flash("⚠ ${e.javaClass.simpleName}: ${e.message}".take(80), 260, 8000)
    })
    private var job: Job? = null
    var island: Island? = null
    var bar: Bar? = null
    val isRunning get() = job?.isActive == true

    private var curTask = ""
    private var curHistory: MutableList<String>? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    @Volatile private var lastEvent = 0L

    override fun onServiceConnected() {
        instance = this
        ChatLog.init(this)
        island = Island(this).also { it.show() }
        bar = Bar(this, { stop() }, { followUp(it) })
        tts = TextToSpeech(this) { st ->
            if (st == TextToSpeech.SUCCESS) { tts?.setLanguage(Locale("ru", "RU")); ttsReady = true }
        }
        Extras.start(this)
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        // запоминаем, когда экран менялся в последний раз (чужие окна), чтобы не ждать вслепую
        if (e != null && e.packageName?.toString() != packageName) lastEvent = SystemClock.uptimeMillis()
    }

    override fun onInterrupt() {}

    override fun onUnbind(i: Intent?): Boolean {
        instance = null; Extras.stop(); island?.hide(); bar?.hide(); tts?.shutdown(); scope.cancel()
        return super.onUnbind(i)
    }

    /** Ждёт, пока экран перестанет меняться (быстрее, чем фиксированная пауза) */
    private suspend fun awaitIdle(quiet: Long = 250, max: Long = 1300) {
        val start = SystemClock.uptimeMillis()
        delay(120)
        while (SystemClock.uptimeMillis() - lastEvent < quiet && SystemClock.uptimeMillis() - start < max) delay(60)
    }

    /** Личный ключ ИИ пользователя (вкладка «Ключ») */
    private fun geminiKey(): String = getSharedPreferences("ghosteyes", MODE_PRIVATE).getString("gemkey", "").orEmpty()

    private fun speak(t: String) { if (ttsReady && t.isNotBlank()) tts?.speak(t.take(1500), TextToSpeech.QUEUE_FLUSH, null, "ge") }

    private fun fmtSecs(s: Float) = if (s < 10f) "%.1f с".format(s) else "${s.toInt()} с"

    /** Уведомление, когда ответ готов (если окно приложения не открыто) */
    private fun notifyDone(title: String, text: String) {
        if (ChatLog.appVisible) return
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("answers", "Ответы GhostEyes", NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(this, "answers").setSmallIcon(R.drawable.ic_chat).setContentTitle(title)
            .setContentText(text.take(120)).setStyle(Notification.BigTextStyle().bigText(text.take(400)))
            .setContentIntent(pi).setAutoCancel(true).build()
        nm.notify(2, n)
    }

    fun stop() {
        job?.cancel()
        ChatLog.add(false, "Остановлено").status = true
        ChatLog.setRunning(false)
        island?.flash("Остановлено", 180, 1800)
        bar?.finish("Остановлено")
        Extras.state(this, false, "")
    }

    /** Новая команда «на ходу»: если агент ещё работает, она добавляется к задаче; если закончил, запускается новая. */
    fun followUp(text: String) {
        if (isRunning) {
            ChatLog.add(true, text)
            curTask += "\n[NEW instruction from the user, it overrides earlier ones]: $text"
            curHistory?.add("(user added: $text)")
            island?.set(("Принял: $text").take(40), 260)
        } else run(text, goHome = false)
    }

    // ---------- Первый запрос: ответ в чате потоком (буквы появляются по мере ответа) ----------
    private fun imageUrl(prompt: String) =
        "https://image.pollinations.ai/prompt/" + Uri.encode("$prompt, highly detailed, sharp focus, professional quality") +
            "?width=1024&height=1024&nologo=true&model=flux&enhance=true&seed=${(0..999999).random()}"

    private suspend fun chatStream(task: String, hist: JSONArray, image: Bitmap?, doc: Docs.Doc?): ChatOut {
        val body = withContext(Dispatchers.IO) {
            val b = JSONObject().put("phase", "chat").put("task", task).put("history", hist).put("memory", Memory.json(this@AgentService))
            if (image != null) b.put("image_b64", Pics.toB64(image))
            if (doc != null) {
                b.put("doc_name", doc.name)
                doc.text?.let { b.put("doc_text", it) }
                doc.pdfB64?.let { b.put("pdf_b64", it) }
            }
            b
        }
        val key = geminiKey()
        val ch = Channel<String>(Channel.UNLIMITED)
        scope.launch(Dispatchers.IO) {
            try { Api.chat(body, key) { ch.trySend(it) } }
            catch (e: Exception) { ch.trySend("\u0001ERR " + (e.message ?: "ошибка сети")) }
            finally { ch.close() }
        }
        val raw = StringBuilder()
        var header: String? = null
        var msg: ChatLog.Msg? = null
        var lastUi = 0L
        fun visible(): String {
            val s = raw.toString()
            val i = s.indexOf("[REMEMBER]")
            return (if (i >= 0) s.substring(0, i) else s).trimStart()
        }
        for (chunk in ch) {
            raw.append(chunk)
            if (raw.startsWith("\u0001ERR")) continue
            if (header == null) {
                val nl = raw.indexOf("\n")
                if (nl < 0) continue
                val first = raw.substring(0, nl).trim()
                raw.delete(0, nl + 1)
                if (first.startsWith("[")) header = first
                else { raw.insert(0, first + "\n"); header = "[CHAT]" }
            }
            if (header!!.startsWith("[CHAT]")) {
                val vis = visible()
                if (msg == null && vis.isNotEmpty()) msg = ChatLog.add(false, "")
                val now = SystemClock.uptimeMillis()
                val m = msg
                if (m != null && now - lastUi > 70) { ChatLog.update(m, vis); lastUi = now }
            }
        }
        val all = raw.toString()
        if (all.startsWith("\u0001ERR")) return ChatOut.Fail(all.removePrefix("\u0001ERR").trim())
        val h = header ?: all.trim()
        if (h.startsWith("[PHONE]")) return ChatOut.Phone
        if (h.startsWith("[IMAGE]")) {
            val parts = h.removePrefix("[IMAGE]").trim().split("|", limit = 2)
            return ChatOut.Image(parts[0].trim(), parts.getOrNull(1)?.trim().orEmpty().ifBlank { "Готово" })
        }
        val finalText = visible()
        val facts = all.lines().map { it.trim() }.filter { it.startsWith("[REMEMBER]") }
            .map { it.removePrefix("[REMEMBER]").trim() }.filter { it.isNotEmpty() }
        var m = msg
        if (m == null && finalText.isNotEmpty()) m = ChatLog.add(false, "")
        if (m != null) ChatLog.update(m, finalText)
        return ChatOut.Done(m, finalText, facts)
    }

    fun run(task: String, goHome: Boolean = true, voice: Boolean = false, image: Bitmap? = null,
            doc: Docs.Doc? = null, onUi: (String) -> Unit = {}) {
        curTask = task
        val hist = ChatLog.history(12)                       // память чата: прошлые сообщения
        ChatLog.add(true, task, image).file = doc?.name
        if (geminiKey().isBlank()) {
            ChatLog.add(false, "Сначала добавь свой ключ ИИ: вкладка «Ключ» внизу. Это бесплатно: aistudio.google.com → Get API key.").status = true
            return
        }
        ChatLog.setRunning(true)
        val t0 = SystemClock.elapsedRealtime()
        fun secs() = (SystemClock.elapsedRealtime() - t0) / 1000f
        val onStatus: (String) -> Unit = { s ->
            onUi(s)
            val fin = statusIsFinal(s)
            val m = ChatLog.add(false, statusLine(s))
            m.status = true
            if (fin) {
                m.secs = secs()
                ChatLog.setRunning(false)
                if (s.startsWith("Готово")) notifyDone("Готово · думал ${fmtSecs(secs())}", s.substringAfter(": ", "Готово"))
                Extras.state(this, false, "")
            } else Extras.state(this, true, statusText(s))
            island?.let { if (fin) it.flash(statusText(s), 260, 3500) else it.set(statusText(s), 260) }
            bar?.let { if (fin) it.finish(statusText(s)) else it.setStatus(statusText(s)) }
        }
        job?.cancel()
        island?.set("Думаю…", 200)
        Extras.state(this, true, "Думаю…")
        job = scope.launch {
            val history = mutableListOf<String>()
            curHistory = history
            val approved = mutableSetOf<String>()
            var waits = 0
            var fails = 0
            val wantChat = goHome && (image != null || doc != null || !PHONE_RE.containsMatchIn(task))
            if (wantChat) {
                when (val out = chatStream(task, hist, image, doc)) {
                    is ChatOut.Phone -> {}
                    is ChatOut.Fail -> { onStatus("Ошибка: ${out.msg}"); return@launch }
                    is ChatOut.Image -> {
                        island?.set("Рисую…", 200)
                        val bmp = withContext(Dispatchers.IO) { Api.download(imageUrl(out.prompt)) }
                        if (bmp != null) {
                            val m = ChatLog.add(false, out.caption, bmp)
                            m.secs = secs()
                            ChatLog.setRunning(false)
                            island?.flash("✓ Картинка готова", 260, 3000)
                            notifyDone("Картинка готова · ${fmtSecs(secs())}", out.caption)
                            Extras.state(this@AgentService, false, "")
                        } else {
                            onStatus("Ошибка: картинка не получилась (бесплатный сервис занят), попробуй через минуту")
                        }
                        return@launch
                    }
                    is ChatOut.Done -> {
                        out.facts.forEach { Memory.add(this@AgentService, it) }
                        out.msg?.let { ChatLog.finish(it, secs()) }
                        ChatLog.setRunning(false)
                        island?.flash(if (out.facts.isNotEmpty()) "✓ Запомнил" else "✓ Ответ готов", 260, 3000)
                        if (voice) speak(out.text)
                        notifyDone("Ответ готов · думал ${fmtSecs(secs())}", out.text)
                        Extras.state(this@AgentService, false, "")
                        return@launch
                    }
                }
            }
            bar?.show()
            if (goHome) { performGlobalAction(GLOBAL_ACTION_HOME); awaitIdle(250, 1200) }
            repeat(MAX_STEPS) {
                while (bar?.typing == true) delay(300)   // пока пользователь печатает в панели, агент ждёт
                val pkg = rootInActiveWindow?.packageName?.toString()
                if (isBanking(pkg)) { onStatus("Остановлено: банковское приложение"); return@launch }
                val els = dumpUi()
                // скриншот нужен, только если список элементов бедный или агент застрял (так быстрее)
                val shot = if (els.size < 14 || waits > 0 || fails > 0) screenshot() else null
                val ui = JSONArray()
                els.forEach { ui.put(JSONObject().put("i", it.id).put("t", it.label).put("k", it.kind)) }
                val body = JSONObject().put("task", curTask).put("current_app", pkg ?: "")
                    .put("history", JSONArray(history)).put("ui", ui)
                if (shot != null) body.put("screenshot_b64", encode(shot))
                val res = try { withContext(Dispatchers.IO) { Api.step(body, geminiKey()) } }
                          catch (e: Exception) { onStatus("Ошибка: ${e.message}"); return@launch }
                val a = res.getString("action"); val args = res.getJSONObject("args")
                val el = els.firstOrNull { it.id == args.optInt("id", -1) }
                if (a != "done") onStatus("$a $args")
                history += "$a $args" + (el?.let { " ('${it.label}')" } ?: "")
                if (bar?.typing == true) { history += "(user is typing; action skipped)"; return@repeat }
                if (res.has("confirm")) {
                    // Одно разрешение действует на то же действие до конца задачи: повторно не спрашиваем
                    val ck = (el?.label ?: res.getString("confirm")).lowercase().trim().take(60)
                    if (ck !in approved) {
                        if (!confirm(res.getString("confirm"))) {
                            history += "(пользователь ОТКАЗАЛ, действие не выполнено)"; delay(400); return@repeat
                        }
                        approved += ck
                        delay(250)                       // дать окну подтверждения закрыться
                    }
                    history += "(пользователь РАЗРЕШИЛ это действие, оно выполнено: проверь экран)"
                }
                val dm = resources.displayMetrics
                val sw = (shot?.width ?: dm.widthPixels).toFloat()
                val sh = (shot?.height ?: dm.heightPixels).toFloat()
                when (a) {
                    "tap" -> {
                        if (el == null) { history += "(нет такого элемента)"; fails++ }
                        else { if (!clickNode(el)) swipe(el.cx, el.cy, el.cx, el.cy, 50); fails = 0 }
                    }
                    "tap_xy" -> {
                        val fx = args.optDouble("x", -1.0); val fy = args.optDouble("y", -1.0)
                        if (fx < 0 || fy < 0) { history += "(нет координат)"; fails++ }
                        else { val tx = (fx / 1000.0 * sw).toFloat(); val ty = (fy / 1000.0 * sh).toFloat(); swipe(tx, ty, tx, ty, 50); fails = 0 }
                    }
                    "long_press" -> {
                        val fx = args.optDouble("x", -1.0); val fy = args.optDouble("y", -1.0)
                        if (el != null) swipe(el.cx, el.cy, el.cx, el.cy, 900)
                        else if (fx >= 0 && fy >= 0) { val tx = (fx / 1000.0 * sw).toFloat(); val ty = (fy / 1000.0 * sh).toFloat(); swipe(tx, ty, tx, ty, 900) }
                        else { history += "(нет цели для долгого нажатия)"; fails++ }
                    }
                    "type_text" -> {
                        if (!typeInto(el, args.optString("text"))) { history += "(не удалось ввести текст)"; fails++ } else fails = 0
                    }
                    "swipe" -> scrollScreen(args.optString("dir"))
                    "open_app" -> { openApp(args.optString("name"), history); awaitIdle(300, 2000) }
                    "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
                    "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
                    "wait" -> {}
                    // прямые действия без нажатий по экрану
                    "calc" -> history += "(calc: ${args.optString("expr")} = ${Calc.formatExpr(args.optString("expr"))})"
                    "alarm" -> history += "(" + Actions.alarm(this@AgentService, args.optInt("hour"), args.optInt("minute"), args.optString("label")) + ")"
                    "timer" -> history += "(" + Actions.timer(this@AgentService, args.optInt("seconds")) + ")"
                    "torch" -> history += "(" + Actions.torch(this@AgentService, args.optBoolean("on", true)) + ")"
                    "volume" -> history += "(" + Actions.volume(this@AgentService, args.optString("dir")) + ")"
                    "web_search" -> history += "(" + Actions.webSearch(this@AgentService, args.optString("query")) + ")"
                    "navigate" -> history += "(" + Actions.navigate(this@AgentService, args.optString("query")) + ")"
                    "dial" -> history += "(" + Actions.dial(this@AgentService, args.optString("number")) + ")"
                    "copy" -> history += "(" + Actions.copy(this@AgentService, args.optString("text")) + ")"
                    "info" -> history += "(" + Actions.info(this@AgentService) + ")"
                    "uninstall" -> history += "(" + uninstall(args.optString("name")) + ")"
                    "done" -> {
                        val summary = args.optString("summary")
                        onStatus("Готово: $summary")
                        if (voice) speak(summary)
                        return@launch
                    }
                }
                if (a == "wait") { waits++ } else { waits = 0 }
                if (waits >= 2) history += "(system: you already waited $waits times; do something else now: tap, tap_xy, scroll, back or done)"
                awaitIdle(250, 1300)
            }
            onStatus("Лимит шагов")
        }
    }

    // ---------- Чтение экрана ----------
    private suspend fun screenshot(): Bitmap? = suspendCancellableCoroutine { c ->
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(r: ScreenshotResult) {
                val hw = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                val bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                r.hardwareBuffer.close(); c.resume(bmp)
            }
            override fun onFailure(code: Int) { c.resume(null) }
        })
    }

    private fun encode(bmp: Bitmap): String {
        val s = 540f / bmp.width
        val small = Bitmap.createScaledBitmap(bmp, 540, (bmp.height * s).toInt(), true)
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, 55, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun dumpUi(): List<El> {
        val root = rootInActiveWindow ?: return emptyList()
        val out = mutableListOf<El>()
        val r = Rect()
        fun walk(n: AccessibilityNodeInfo?, inClick: Boolean) {
            if (n == null || out.size >= 80) return
            if (n.isVisibleToUser) {
                val own = (n.text ?: n.contentDescription ?: n.hintText)?.toString()?.replace("\n", " ")?.trim().orEmpty()
                val interactive = n.isClickable || n.isEditable || n.isScrollable
                if (interactive || (own.isNotEmpty() && !inClick)) {
                    val label = own.ifEmpty { descText(n) }
                        .ifEmpty { n.viewIdResourceName?.substringAfterLast('/') ?: n.className?.toString()?.substringAfterLast('.') ?: "?" }
                        .take(60)
                    val kind = when {
                        n.isEditable -> "input"
                        n.isClickable -> "button"
                        n.isScrollable -> "scroll"
                        else -> "text"
                    }
                    n.getBoundsInScreen(r)
                    out += El(out.size + 1, label, kind, n, r.exactCenterX(), r.exactCenterY())
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), inClick || n.isClickable)
        }
        walk(root, false)
        return out
    }

    private fun descText(n: AccessibilityNodeInfo): String {
        val parts = mutableListOf<String>()
        fun go(x: AccessibilityNodeInfo?) {
            if (x == null || parts.size >= 3) return
            val t = (x.text ?: x.contentDescription)?.toString()?.trim().orEmpty()
            if (t.isNotEmpty()) parts += t
            for (i in 0 until x.childCount) go(x.getChild(i))
        }
        for (i in 0 until n.childCount) go(n.getChild(i))
        return parts.joinToString(" | ").replace("\n", " ")
    }

    // ---------- Действия ----------
    private fun clickNode(el: El): Boolean {
        var n: AccessibilityNodeInfo? = el.node
        while (n != null) {
            if (n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            n = n.parent
        }
        return false
    }

    /** Вводит текст. Если поле не принимает SET_TEXT (бывает в мессенджерах), вставляет через буфер обмена. */
    private fun typeInto(el: El?, text: String): Boolean {
        val node = el?.node?.takeIf { it.isEditable }
            ?: rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,
            Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) })
        node.refresh()
        if (!ok || node.text?.toString() != text) {
            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("GhostEyes", text))
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, node.text?.length ?: 0)
            })
            return node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }
        return true
    }

    private suspend fun scrollScreen(dir: String) {
        val w = resources.displayMetrics.widthPixels / 2f
        val h = resources.displayMetrics.heightPixels.toFloat()
        if (dir == "up") swipe(w, h * 0.3f, w, h * 0.7f, 350) else swipe(w, h * 0.7f, w, h * 0.3f, 350)
    }

    private suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long) =
        suspendCancellableCoroutine<Unit> { c ->
            val p = Path().apply { moveTo(x1, y1); if (x1 != x2 || y1 != y2) lineTo(x2, y2) }
            val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, ms)).build()
            dispatchGesture(g, object : GestureResultCallback() {
                override fun onCompleted(d: GestureDescription?) { c.resume(Unit) }
                override fun onCancelled(d: GestureDescription?) { c.resume(Unit) }
            }, null)
        }

    /** Открывает приложение, даже если название написано с ошибкой, другим регистром или по-русски. */
    private fun openApp(name: String, history: MutableList<String>): String? {
        val pm = packageManager
        val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(q, 0)
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
            .filter { !isBanking(it.second) && it.second != packageName }
            .distinctBy { it.second }
        val hits = AppMatch.best(name, apps)
        val top = hits.firstOrNull()
        if (top == null || top.score < 0.6) {
            history += "(приложение «$name» не найдено; похожие: " + hits.take(5).joinToString { it.label } + ")"
            return null
        }
        val intent = pm.getLaunchIntentForPackage(top.pkg) ?: return null
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        history += "(открыто: ${top.label})"
        return top.label
    }

    // ---------- Удаление приложений ----------
    private fun isUserApp(pkg: String): Boolean = try {
        (packageManager.getApplicationInfo(pkg, 0).flags and ApplicationInfo.FLAG_SYSTEM) == 0
    } catch (e: Exception) { false }

    /** Удаление приложения: ВСЕГДА с подтверждением пользователя. Системные и банковские приложения не трогаем. */
    private suspend fun uninstall(name: String): String {
        val pm = packageManager
        val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(q, 0)
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
            .filter { !isBanking(it.second) && it.second != packageName && isUserApp(it.second) }
            .distinctBy { it.second }
        val hit = AppMatch.best(name, apps).firstOrNull()
        if (hit == null || hit.score < 0.6) return "приложение «$name» не найдено среди тех, что можно удалить (системные и банковские не трогаю)"
        if (!confirm("Удалить приложение «${hit.label}»?")) return "пользователь отказался, «${hit.label}» не удалено"
        startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${hit.pkg}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return if (pressSystemOk()) "«${hit.label}» удаляется" else "окно удаления открыто, подтверди его вручную"
    }

    /** Системное окно удаления рисует установщик Android. Пользователь уже сказал «Да» в GhostEyes, поэтому нажимаем «ОК» за него. */
    private suspend fun pressSystemOk(): Boolean {
        val labels = listOf("ok", "ок", "uninstall", "удалить", "да", "yes")
        repeat(8) {
            delay(500)
            val root = rootInActiveWindow
            if (root != null && root.packageName?.toString()?.contains("packageinstaller", true) == true) {
                for (l in labels) {
                    for (n in root.findAccessibilityNodeInfosByText(l)) {
                        if (n.text?.toString()?.trim()?.equals(l, true) != true) continue
                        var x: AccessibilityNodeInfo? = n
                        while (x != null) {
                            if (x.isClickable && x.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                            x = x.parent
                        }
                    }
                }
            }
        }
        return false
    }

    // Подтверждение: стеклянное окно поверх любого приложения, фон за ним размывается системой
    private suspend fun confirm(summary: String): Boolean = suspendCancellableCoroutine { c ->
        val ctx = this
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; setPadding(ctx.dp(20), ctx.dp(20), ctx.dp(20), ctx.dp(20))
            background = GradientDrawable().apply {
                setColor(Color.argb(190, 20, 20, 24)); cornerRadius = ctx.dp(28).toFloat()
                setStroke(ctx.dp(1), Color.argb(110, 255, 255, 255))
            }
        }
        val frame = FrameLayout(ctx)
        frame.addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply {
            marginStart = ctx.dp(20); marginEnd = ctx.dp(20)
        })
        panel.addView(TextView(ctx).apply { text = "GhostEyes хочет:\n\n$summary"; textSize = 17f; setTextColor(Color.WHITE) })
        fun finish(ok: Boolean) { wm.removeView(frame); if (c.isActive) c.resume(ok) }
        panel.addView(Glass.button(ctx, "Да", false, backdrop = false).apply { setOnClickListener { finish(true) } },
            LinearLayout.LayoutParams(-1, ctx.dp(52)).apply { topMargin = ctx.dp(16) })
        panel.addView(Glass.button(ctx, "Нет", false, backdrop = false).apply { setOnClickListener { finish(false) } },
            LinearLayout.LayoutParams(-1, ctx.dp(52)).apply { topMargin = ctx.dp(8) })
        val lp = WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, 0,
            PixelFormat.TRANSLUCENT)
        if (Build.VERSION.SDK_INT >= 31) {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND or WindowManager.LayoutParams.FLAG_DIM_BEHIND
            lp.blurBehindRadius = 40
            lp.dimAmount = 0.25f
        }
        wm.addView(frame, lp)
    }
}
