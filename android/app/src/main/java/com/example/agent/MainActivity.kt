package com.example.agent

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject
import java.io.File

private const val M = -1
private const val W = -2

class MainActivity : AppCompatActivity() {
    private val c: Context get() = this
    private val prefs by lazy { getSharedPreferences("ghosteyes", MODE_PRIVATE) }
    private lateinit var bg: ImageView
    private lateinit var scrim: View
    private lateinit var content: FrameLayout
    private var light = false
    private var chat: LinearLayout? = null
    private var scroll: ScrollView? = null
    private var sendBtn: TextView? = null
    private var running = false
    private var mic: TextView? = null
    private val messages = mutableListOf<Pair<Boolean, String>>()  // (от меня?, текст)

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            contentResolver.openInputStream(uri)?.use { i ->
                File(filesDir, "wallpaper.jpg").outputStream().use { o -> i.copyTo(o) }
            }
            setWallpaper("custom")
        }
    }

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r[Manifest.permission.RECORD_AUDIO] == true) toggleVoice()
    }

    private fun toggleVoice() {
        if (VoiceService.running) {
            stopService(Intent(c, VoiceService::class.java)); mic?.text = "🎙"; return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            askMic.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)); return
        }
        if (AgentService.instance == null) addMsg(false, "Включи службу доступности GhostEyes (кнопка ⚙), без неё я не смогу управлять телефоном.")
        startForegroundService(Intent(c, VoiceService::class.java)); mic?.text = "🔴"
        addMsg(false, "Голосовой режим включён. Скажи «Ghost Eyes» и команду.")
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val root = FrameLayout(c)
        bg = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        scrim = View(c).apply { setBackgroundColor(Color.argb(100, 0, 0, 0)); visibility = View.GONE }
        content = FrameLayout(c)
        root.addView(bg, FrameLayout.LayoutParams(M, M))
        root.addView(scrim, FrameLayout.LayoutParams(M, M))
        root.addView(content, FrameLayout.LayoutParams(M, M))
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val i = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            content.setPadding(i.left, i.top, i.right, i.bottom); insets
        }
        setContentView(root)
        applyWallpaper(); handle(intent); route()
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); handle(i); route() }

    private fun handle(i: Intent?) {
        i?.data?.getQueryParameter("token")?.let { prefs.edit().putString("jwt", it).apply() }
    }

    private fun route() {
        content.removeAllViews(); chat = null
        when {
            prefs.getString("jwt", null) == null -> showWelcome()
            prefs.getString("wp", null) == null -> showWallpaperPicker()
            else -> showChat()
        }
    }

    // ---------- Обои ----------
    private fun setWallpaper(kind: String) { prefs.edit().putString("wp", kind).apply(); applyWallpaper(); route() }

    private fun applyWallpaper() {
        val wp = prefs.getString("wp", "black")
        light = wp == "white"
        bg.setBackgroundColor(if (light) Color.WHITE else Color.BLACK)
        bg.setImageBitmap(if (wp == "custom") loadScaled(File(filesDir, "wallpaper.jpg")) else null)
        scrim.visibility = if (wp == "custom") View.VISIBLE else View.GONE
        WindowCompat.getInsetsController(window, bg).isAppearanceLightStatusBars = light
    }

    private fun loadScaled(f: File): Bitmap? {
        if (!f.exists()) return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var s = 1
        while (o.outWidth / (s * 2) >= 1440) s *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
    }

    // ---------- Экраны ----------
    private fun label(t: String, sp: Float, bold: Boolean = false, alpha: Float = 1f) = TextView(c).apply {
        text = t; textSize = sp; setTextColor(Glass.fg(light)); this.alpha = alpha; gravity = Gravity.CENTER
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun column() = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(c.dp(28), c.dp(28), c.dp(28), c.dp(28))
    }

    private fun showWelcome() {
        val col = column()
        col.addView(label("GhostEyes", 42f, true))
        col.addView(label("ИИ, который пользуется телефоном за тебя", 16f, alpha = 0.7f),
            LinearLayout.LayoutParams(W, W).apply { topMargin = c.dp(8) })
        col.addView(Glass.button(c, "Войти через Яндекс", light).apply {
            setOnClickListener {
                CustomTabsIntent.Builder().build().launchUrl(this@MainActivity, Uri.parse("${Api.BASE_URL}/login"))
            }
        }, LinearLayout.LayoutParams(M, c.dp(56)).apply { topMargin = c.dp(48) })
        content.addView(col, FrameLayout.LayoutParams(M, M))
    }

    private fun showWallpaperPicker() {
        val col = column()
        col.addView(label("Выбери обои чата", 26f, true))
        val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        row.addView(card("Чёрные", Color.BLACK) { setWallpaper("black") })
        row.addView(card("Белые", Color.WHITE) { setWallpaper("white") })
        row.addView(card("Свои", null) { pickImage.launch("image/*") })
        col.addView(row, LinearLayout.LayoutParams(W, W).apply { topMargin = c.dp(32) })
        content.addView(col, FrameLayout.LayoutParams(M, M))
    }

    private fun card(title: String, color: Int?, onClick: () -> Unit) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(c.dp(8), 0, c.dp(8), 0)
        val prev = FrameLayout(c).apply {
            background = if (color != null) GradientDrawable().apply {
                setColor(color); cornerRadius = c.dp(22).toFloat(); setStroke(c.dp(2), Color.argb(120, 140, 140, 140))
            } else Glass.bg(c, light, 22, true)
            if (color == null) addView(label("+", 40f, true), FrameLayout.LayoutParams(W, W, Gravity.CENTER))
        }
        addView(prev, LinearLayout.LayoutParams(c.dp(96), c.dp(170)))
        addView(label(title, 15f), LinearLayout.LayoutParams(W, W).apply { topMargin = c.dp(8) })
        setOnClickListener { onClick() }; Glass.press(this)
    }

    private fun showChat() {
        val col = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; setPadding(c.dp(12), c.dp(8), c.dp(12), c.dp(12))
        }
        val bar = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        bar.addView(Glass.button(c, "🖼", light, true).apply { setOnClickListener { content.removeAllViews(); showWallpaperPicker() } },
            LinearLayout.LayoutParams(c.dp(44), c.dp(44)))
        bar.addView(Glass.button(c, "GhostEyes", light),
            LinearLayout.LayoutParams(0, c.dp(44), 1f).apply { marginStart = c.dp(8); marginEnd = c.dp(8) })
        val micBtn = Glass.button(c, if (VoiceService.running) "🔴" else "🎙", light, true).apply { setOnClickListener { toggleVoice() } }
        mic = micBtn
        bar.addView(micBtn, LinearLayout.LayoutParams(c.dp(44), c.dp(44)).apply { marginEnd = c.dp(8) })
        bar.addView(Glass.button(c, "⚙", light, true).apply {
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } },
            LinearLayout.LayoutParams(c.dp(44), c.dp(44)))
        col.addView(bar, LinearLayout.LayoutParams(M, W))

        val chatView = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(0, c.dp(8), 0, c.dp(8)) }
        val scrollView = ScrollView(c).apply { isVerticalScrollBarEnabled = false; addView(chatView) }
        chat = chatView; scroll = scrollView
        col.addView(scrollView, LinearLayout.LayoutParams(M, 0, 1f))

        val input = EditText(c).apply {
            hint = "Что сделать на телефоне?"; setHintTextColor(Color.argb(130, if (light) 0 else 255, if (light) 0 else 255, if (light) 0 else 255))
            setTextColor(Glass.fg(light)); maxLines = 4
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            background = Glass.bg(c, light, 26); setPadding(c.dp(18), c.dp(12), c.dp(18), c.dp(12))
        }
        val sendView = Glass.button(c, if (running) "■" else "↑", light, true).apply { setOnClickListener { onSend(input) } }
        sendBtn = sendView
        val barIn = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        barIn.addView(input, LinearLayout.LayoutParams(0, W, 1f).apply { marginEnd = c.dp(8) })
        barIn.addView(sendView, LinearLayout.LayoutParams(c.dp(48), c.dp(48)))
        col.addView(barIn, LinearLayout.LayoutParams(M, W))
        content.addView(col, FrameLayout.LayoutParams(M, M))

        if (messages.isEmpty()) messages += false to
            "Привет! Напиши, что сделать, например: «открой Телеграм и напиши @user привет». Перед отправкой и оплатой я спрошу тебя."
        messages.forEach { bubble(it.first, it.second) }
    }

    // ---------- Чат ----------
    private fun bubble(mine: Boolean, text: String) {
        val tv = TextView(c).apply {
            this.text = text; textSize = 16f; setTextColor(Glass.fg(light))
            background = Glass.bg(c, light, 20, strong = mine)
            setPadding(c.dp(14), c.dp(10), c.dp(14), c.dp(10))
            maxWidth = (resources.displayMetrics.widthPixels * 0.78).toInt()
        }
        chat?.addView(tv, LinearLayout.LayoutParams(W, W).apply {
            gravity = if (mine) Gravity.END else Gravity.START; topMargin = c.dp(6)
        })
        scroll?.post { scroll?.fullScroll(View.FOCUS_DOWN) }
    }

    private fun addMsg(mine: Boolean, text: String) { messages += mine to text; bubble(mine, text) }

    private fun setRunning(r: Boolean) { running = r; sendBtn?.text = if (r) "■" else "↑" }

    private fun onSend(input: EditText) {
        if (running) { AgentService.instance?.stop(); addMsg(false, "Остановлено"); setRunning(false); return }
        val task = input.text.toString().trim(); if (task.isEmpty()) return
        val jwt = prefs.getString("jwt", null) ?: return route()
        addMsg(true, task); input.setText("")
        val svc = AgentService.instance
        if (svc == null) { addMsg(false, "Включи службу доступности GhostEyes (кнопка ⚙ сверху) и попробуй ещё раз."); return }
        setRunning(true)
        svc.run(task, jwt) { s -> runOnUiThread { addMsg(false, pretty(s)); if (isFinal(s)) setRunning(false) } }
    }

    private fun isFinal(s: String) = listOf("Готово", "Ошибка", "Остановлено", "Лимит", "Нет скриншота").any { s.startsWith(it) }

    private fun pretty(s: String): String {
        val name = s.substringBefore(' '); val js = s.substringAfter(' ', "{}")
        return try {
            val a = JSONObject(js)
            when (name) {
                "tap" -> "👆 Нажимаю"
                "swipe" -> "↕ Листаю"
                "type_text" -> "⌨ Пишу: ${a.optString("text")}"
                "open_app" -> "Открываю ${a.optString("name")}"
                "back" -> "Назад"; "home" -> "На главный экран"; "wait" -> "Жду…"
                else -> s
            }
        } catch (e: Exception) { s }
    }
}
