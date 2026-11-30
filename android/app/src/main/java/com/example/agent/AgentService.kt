package com.example.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.Base64
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

class AgentService : AccessibilityService() {
    companion object {
        var instance: AgentService? = null
        const val SHOT_W = 720
        const val MAX_STEPS = 30
        // Код-уровень: банки не трогаем, что бы ни сказала модель
        val DENY = setOf("ru.sberbankmobile", "com.idamob.tinkoff.android", "ru.vtb24.mobilebanking.android",
            "ru.alfabank.mobile.android", "ru.raiffeisen.mobile.new", "ru.yandex.bank", "ru.gazprombank.android.mobilebank")
        fun isBanking(pkg: String?) = pkg != null && (pkg in DENY || pkg.contains("bank", true))
    }

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var job: Job? = null
    var island: Island? = null
    val isRunning get() = job?.isActive == true

    override fun onServiceConnected() { instance = this; island = Island(this).also { it.show() } }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onUnbind(i: Intent?): Boolean { instance = null; island?.hide(); scope.cancel(); return super.onUnbind(i) }

    fun stop() { job?.cancel(); island?.flash("Остановлено", 180, 1800) }

    fun run(task: String, jwt: String, onUi: (String) -> Unit) {
        val onStatus: (String) -> Unit = { s ->
            onUi(s)
            island?.let { if (statusIsFinal(s)) it.flash(statusText(s), 260, 3500) else it.set(statusText(s), 260) }
        }
        job?.cancel()
        island?.set("Работаю…", 200)
        job = scope.launch {
            val history = mutableListOf<String>()
            performGlobalAction(GLOBAL_ACTION_HOME); delay(800)
            repeat(MAX_STEPS) {
                val pkg = rootInActiveWindow?.packageName?.toString()
                if (isBanking(pkg)) { onStatus("Остановлено: банковское приложение"); return@launch }
                val bmp = screenshot()
                if (bmp == null) { onStatus("Нет скриншота"); return@launch }
                val scale = SHOT_W.toFloat() / bmp.width
                val small = Bitmap.createScaledBitmap(bmp, SHOT_W, (bmp.height * scale).toInt(), true)
                val out = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 70, it) }
                val body = JSONObject().put("task", task).put("width", small.width).put("height", small.height)
                    .put("current_app", pkg ?: "").put("history", org.json.JSONArray(history))
                    .put("screenshot_b64", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
                val res = try { withContext(Dispatchers.IO) { Api.step(jwt, body) } }
                          catch (e: Exception) { onStatus("Ошибка: ${e.message}"); return@launch }
                val a = res.getString("action"); val args = res.getJSONObject("args")
                onStatus("$a $args"); history += "$a $args"
                if (res.has("confirm") && !confirm(res.getString("confirm"))) {
                    history += "(пользователь ОТКАЗАЛ, действие не выполнено)"; delay(500); return@repeat
                }
                fun px(k: String) = (args.getDouble(k) / scale).toFloat()
                when (a) {
                    "tap" -> swipe(px("x"), px("y"), px("x"), px("y"), 50)
                    "swipe" -> swipe(px("x1"), px("y1"), px("x2"), px("y2"), 400)
                    "type_text" -> typeText(args.getString("text"))
                    "open_app" -> if (!openApp(args.getString("name"))) history += "(приложение не найдено)"
                    "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
                    "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
                    "wait" -> {}
                    "request_confirmation" -> {
                        val ok = confirm(args.getString("summary"))
                        history += if (ok) "(пользователь подтвердил)" else "(пользователь ОТКАЗАЛ — не выполнять)"
                    }
                    "done" -> { onStatus("Готово: ${args.optString("summary")}"); return@launch }
                }
                delay(1200)
            }
            onStatus("Лимит шагов")
        }
    }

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

    private suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long) =
        suspendCancellableCoroutine<Unit> { c ->
            val p = Path().apply { moveTo(x1, y1); if (x1 != x2 || y1 != y2) lineTo(x2, y2) }
            val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, ms)).build()
            dispatchGesture(g, object : GestureResultCallback() {
                override fun onCompleted(d: GestureDescription?) { c.resume(Unit) }
                override fun onCancelled(d: GestureDescription?) { c.resume(Unit) }
            }, null)
        }

    private fun typeText(text: String) {
        val node = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return
        val old = if (node.isShowingHintText) "" else node.text?.toString() ?: ""
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,
            Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, old + text) })
    }

    private fun openApp(name: String): Boolean {
        val pm = packageManager
        val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val hit = pm.queryIntentActivities(q, 0).firstOrNull {
            it.loadLabel(pm).toString().contains(name, true) && !isBanking(it.activityInfo.packageName)
        } ?: return false
        startActivity(pm.getLaunchIntentForPackage(hit.activityInfo.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }

    // Подтверждение: стеклянное окно поверх любого приложения
    private suspend fun confirm(summary: String): Boolean = suspendCancellableCoroutine { c ->
        val ctx = this
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val v = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; setPadding(ctx.dp(20), ctx.dp(20), ctx.dp(20), ctx.dp(20))
            background = GradientDrawable().apply {
                setColor(Color.argb(235, 20, 20, 24)); cornerRadius = ctx.dp(28).toFloat()
                setStroke(ctx.dp(1), Color.argb(100, 255, 255, 255))
            }
        }
        v.addView(TextView(ctx).apply { text = "GhostEyes хочет:\n\n$summary"; textSize = 17f; setTextColor(Color.WHITE) })
        fun finish(ok: Boolean) { wm.removeView(v); if (c.isActive) c.resume(ok) }
        v.addView(Glass.button(ctx, "Разрешить", false).apply { setOnClickListener { finish(true) } },
            LinearLayout.LayoutParams(-1, ctx.dp(52)).apply { topMargin = ctx.dp(16) })
        v.addView(Glass.button(ctx, "Отклонить", false).apply { setOnClickListener { finish(false) } },
            LinearLayout.LayoutParams(-1, ctx.dp(52)).apply { topMargin = ctx.dp(8) })
        val lp = WindowManager.LayoutParams(-1, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, 0,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.CENTER; horizontalMargin = 0.05f }
        wm.addView(v, lp)
    }
}
