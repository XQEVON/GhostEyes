package com.example.agent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File

private const val M = -1
private const val W = -2

class MainActivity : AppCompatActivity() {
    private val c: Context get() = this
    private val prefs by lazy { getSharedPreferences("ghosteyes", MODE_PRIVATE) }
    private lateinit var root: FrameLayout
    private lateinit var bg: ImageView
    private lateinit var scrim: View
    private lateinit var content: FrameLayout
    private var light = false
    private var chat: LinearLayout? = null
    private var scroll: ScrollView? = null
    private var sendBtn: ImageView? = null
    private var mic: ImageView? = null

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

    private fun setMicState(on: Boolean) {
        mic?.setColorFilter(if (on) Color.rgb(255, 69, 58) else Glass.fg(light))
    }

    private fun toggleVoice() {
        if (VoiceService.running) {
            stopService(Intent(c, VoiceService::class.java)); setMicState(false); return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            askMic.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)); return
        }
        if (AgentService.instance == null) ChatLog.add(false, "Включи службу доступности GhostEyes (кнопка настроек сверху), без неё я не смогу управлять телефоном.")
        startForegroundService(Intent(c, VoiceService::class.java)); setMicState(true)
        ChatLog.add(false, "Голосовой режим включён. Скажи «Ghost Eyes» и команду.")
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        root = FrameLayout(c)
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

    override fun onResume() {
        super.onResume()
        ChatLog.listener = { runOnUiThread { refreshChat() } }
        refreshChat()
    }

    override fun onPause() { super.onPause(); ChatLog.listener = null }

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

    // ---------- Обои и стекло ----------
    private fun setWallpaper(kind: String) { prefs.edit().putString("wp", kind).apply(); applyWallpaper(); route() }

    private fun applyWallpaper() {
        val wp = prefs.getString("wp", "black")
        light = wp == "white"
        bg.setBackgroundColor(if (light) Color.WHITE else Color.BLACK)
        val bmp = if (wp == "custom") loadScaled(File(filesDir, "wallpaper.jpg")) else null
        bg.setImageBitmap(bmp)
        scrim.visibility = if (bmp != null) View.VISIBLE else View.GONE
        WindowCompat.getInsetsController(window, bg).isAppearanceLightStatusBars = light
        rebuildBackdrop(bmp)
    }

    /** Строит размытую копию обоев: под стеклянными кнопками будет настоящее матовое стекло */
    private fun rebuildBackdrop(bmp: Bitmap?) {
        if (bmp == null) { GlassBackdrop.clear(); invalidateAll(content); return }
        if (root.width == 0 || root.height == 0) { root.post { rebuildBackdrop(bmp) }; return }
        GlassBackdrop.build(bmp, root.width, root.height, 100)
        invalidateAll(content)
    }

    private fun invalidateAll(v: View) {
        v.invalidate()
        if (v is ViewGroup) for (i in 0 until v.childCount) invalidateAll(v.getChildAt(i))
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
        col.addView(ImageView(c).apply { setImageResource(R.drawable.ic_launcher_foreground) },
            LinearLayout.LayoutParams(c.dp(140), c.dp(140)))
        col.addView(label("GhostEyes", 42f, true))
        col.addView(label("ИИ, который пользуется телефоном за тебя", 16f, alpha = 0.7f),
            LinearLayout.LayoutParams(W, W).apply { topMargin = c.dp(8) })
        col.addView(Glass.button(c, "Войти через Яндекс", light).apply {
            setOnClickListener {
                CustomTabsIntent.Builder().build().launchUrl(this@MainActivity, Uri.parse("${Api.BASE_URL}/login"))
            }
        }, LinearLayout.LayoutParams(M, c.dp(56)).apply { topMargin = c.dp(40) })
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
        val prev = FrameLayout(c)
        if (color != null) {
            prev.background = GradientDrawable().apply {
                setColor(color); cornerRadius = c.dp(22).toFloat(); setStroke(c.dp(2), Color.argb(120, 140, 140, 140))
            }
        } else {
            Glass.style(prev, light, 22, true)
            prev.addView(label("+", 40f, true), FrameLayout.LayoutParams(W, W, Gravity.CENTER))
        }
        addView(prev, LinearLayout.LayoutParams(c.dp(96), c.dp(170)))
        addView(label(title, 15f), LinearLayout.LayoutParams(W, W).apply { topMargin = c.dp(8) })
        setOnClickListener { onClick() }; Glass.press(this)
    }

    private fun showTools() {
        content.removeAllViews(); chat = null
        Tools(this, light, { v -> content.removeAllViews(); content.addView(v, FrameLayout.LayoutParams(M, M)) },
            { route() }).home()
    }

    private fun showChat() {
        val col = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; setPadding(c.dp(12), c.dp(8), c.dp(12), c.dp(12))
        }
        val bar = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        val wpBtn = Glass.iconButton(c, R.drawable.ic_image, light).apply {
            setOnClickListener { content.removeAllViews(); chat = null; showWallpaperPicker() }
        }
        val title = Glass.button(c, "GhostEyes", light)
        val toolsBtn = Glass.iconButton(c, R.drawable.ic_grid, light).apply { setOnClickListener { showTools() } }
        val micBtn = Glass.iconButton(c, R.drawable.ic_mic, light).apply { setOnClickListener { toggleVoice() } }
        mic = micBtn; setMicState(VoiceService.running)
        val setBtn = Glass.iconButton(c, R.drawable.ic_sliders, light).apply {
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        bar.addView(wpBtn, LinearLayout.LayoutParams(c.dp(44), c.dp(44)))
        bar.addView(title, LinearLayout.LayoutParams(0, c.dp(44), 1f).apply { marginStart = c.dp(8); marginEnd = c.dp(8) })
        bar.addView(toolsBtn, LinearLayout.LayoutParams(c.dp(44), c.dp(44)).apply { marginEnd = c.dp(8) })
        bar.addView(micBtn, LinearLayout.LayoutParams(c.dp(44), c.dp(44)).apply { marginEnd = c.dp(8) })
        bar.addView(setBtn, LinearLayout.LayoutParams(c.dp(44), c.dp(44)))
        col.addView(bar, LinearLayout.LayoutParams(M, W))

        val chatView = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(0, c.dp(8), 0, c.dp(8)) }
        val scrollView = ScrollView(c).apply {
            isVerticalScrollBarEnabled = false
            addView(chatView)
            // стекло перерисовывается при прокрутке, чтобы размытый фон оставался на месте
            setOnScrollChangeListener { _, _, _, _, _ ->
                for (i in 0 until chatView.childCount) chatView.getChildAt(i).invalidate()
            }
        }
        chat = chatView; scroll = scrollView
        col.addView(scrollView, LinearLayout.LayoutParams(M, 0, 1f))

        val dim = Color.argb(130, if (light) 0 else 255, if (light) 0 else 255, if (light) 0 else 255)
        val input = EditText(c).apply {
            hint = "Что сделать или о чём спросить?"; setHintTextColor(dim)
            setTextColor(Glass.fg(light)); maxLines = 4
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setPadding(c.dp(18), c.dp(12), c.dp(18), c.dp(12))
        }
        Glass.style(input, light, 26, false)
        val sendView = Glass.iconButton(c, if (ChatLog.running) R.drawable.ic_stop else R.drawable.ic_send, light).apply {
            setOnClickListener { onSend(input) }
        }
        sendBtn = sendView
        val barIn = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        barIn.addView(input, LinearLayout.LayoutParams(0, W, 1f).apply { marginEnd = c.dp(8) })
        barIn.addView(sendView, LinearLayout.LayoutParams(c.dp(48), c.dp(48)))
        col.addView(barIn, LinearLayout.LayoutParams(M, W))
        content.addView(col, FrameLayout.LayoutParams(M, M))

        if (ChatLog.messages.isEmpty()) ChatLog.messages += false to
            "Привет! Я отвечу на вопрос, решу пример, напишу текст, а ещё могу управлять телефоном: «открой Телеграм и напиши @user привет», «поставь будильник на 7:30», «включи фонарик». Перед отправкой и оплатой я спрошу тебя."
        refreshChat()
    }

    // ---------- Чат ----------
    private fun refreshChat() {
        val cv = chat ?: return
        cv.removeAllViews()
        ChatLog.messages.takeLast(100).forEach { bubble(it.first, it.second) }
        sendBtn?.setImageResource(if (ChatLog.running) R.drawable.ic_stop else R.drawable.ic_send)
    }

    private fun bubble(mine: Boolean, text: String) {
        val tv = TextView(c).apply {
            this.text = text; textSize = 16f; setTextColor(Glass.fg(light))
            setPadding(c.dp(14), c.dp(10), c.dp(14), c.dp(10))
            maxWidth = (resources.displayMetrics.widthPixels * 0.78).toInt()
        }
        Glass.style(tv, light, 20, mine)
        chat?.addView(tv, LinearLayout.LayoutParams(W, W).apply {
            gravity = if (mine) Gravity.END else Gravity.START; topMargin = c.dp(6)
        })
        scroll?.post { scroll?.fullScroll(View.FOCUS_DOWN) }
    }

    private fun onSend(input: EditText) {
        if (ChatLog.running) { AgentService.instance?.stop(); return }
        val task = input.text.toString().trim(); if (task.isEmpty()) return
        val jwt = prefs.getString("jwt", null) ?: return route()
        input.setText("")
        val svc = AgentService.instance
        if (svc == null) {
            ChatLog.add(true, task)
            ChatLog.add(false, "Включи службу доступности GhostEyes (кнопка настроек сверху) и попробуй ещё раз.")
            return
        }
        svc.run(task, jwt)
    }
}
