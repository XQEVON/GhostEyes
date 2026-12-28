package com.example.agent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.webkit.WebView
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.*
import java.io.File

private const val M = -1
private const val W = -2
private val ACCENT = Color.rgb(108, 140, 255)

class MainActivity : AppCompatActivity() {
    private val c: Context get() = this
    private val prefs by lazy { getSharedPreferences("ghosteyes", MODE_PRIVATE) }
    private val ui = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private lateinit var root: FrameLayout
    private lateinit var bg: ImageView
    private lateinit var video: TextureView
    private lateinit var scrim: View
    private lateinit var content: FrameLayout
    private var player: MediaPlayer? = null
    private var light = false

    private var body: FrameLayout? = null            // область вкладки над нижней панелью
    private val tabItems = mutableListOf<Pair<ImageView, TextView>>()
    private var tab = 0
    private var onPermissions = false

    private var chat: LinearLayout? = null
    private var scroll: ScrollView? = null
    private var sendBtn: ImageView? = null
    private var mic: ImageView? = null
    private var titleBtn: TextView? = null
    private var inputField: EditText? = null
    private var pendingPhoto: Bitmap? = null
    private var pendingRow: LinearLayout? = null
    private var pendingThumb: ImageView? = null
    private var pendingDoc: Docs.Doc? = null
    private var pendLabel: TextView? = null
    private var pendEdit: View? = null
    private val rows = HashMap<ChatLog.Msg, LinearLayout>()
    private lateinit var snow: SnowView
    private var splash: WebView? = null
    private var pendingPage: String? = null
    private var currentPageId: String? = null

    // ---------- выбор файлов и разрешения ----------
    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            contentResolver.openInputStream(uri)?.use { i ->
                File(filesDir, "wallpaper.jpg").outputStream().use { o -> i.copyTo(o) }
            }
            setWallpaper("custom")
        }
    }

    private val pickVideo = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) ui.launch {
            withContext(Dispatchers.IO) {
                contentResolver.openInputStream(uri)?.use { i ->
                    File(filesDir, "wallpaper.mp4").outputStream().use { o -> i.copyTo(o) }
                }
            }
            setWallpaper("video")
        }
    }

    private val pickPhoto = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) { pendingPhoto = Pics.load(c, uri); updatePending() }
    }

    private val pickDoc = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) ui.launch {
            val d = withContext(Dispatchers.IO) { Docs.read(c, uri) }
            if (d == null) toast("Не получилось прочитать файл")
            else { pendingDoc = d; pendingPhoto = null; updatePending() }
        }
    }

    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val t = r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        val f = inputField
        if (r.resultCode == RESULT_OK && !t.isNullOrBlank() && f != null) {
            f.setText((f.text.toString() + " " + t).trim()); f.setSelection(f.text.length)
        }
    }

    private val askPerms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (onPermissions) showPermissions()
    }

    private fun geminiKey() = prefs.getString("gemkey", "").orEmpty()

    private fun accessibilityOn(): Boolean {
        val v = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        return v.contains(packageName, true) && v.contains("AgentService", true)
    }

    private fun micOn() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun notifOn() = Build.VERSION.SDK_INT < 33 ||
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    // ---------- жизненный цикл ----------
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ChatLog.init(c)
        root = FrameLayout(c)
        bg = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        video = TextureView(c).apply {
            visibility = View.GONE
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { startVideo() }
                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { stopVideo(); return true }
                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
            }
        }
        scrim = View(c).apply { setBackgroundColor(Color.argb(100, 0, 0, 0)); visibility = View.GONE }
        content = FrameLayout(c)
        root.addView(bg, FrameLayout.LayoutParams(M, M))
        root.addView(video, FrameLayout.LayoutParams(M, M))
        root.addView(scrim, FrameLayout.LayoutParams(M, M))
        root.addView(content, FrameLayout.LayoutParams(M, M))
        snow = SnowView(c)
        root.addView(snow, FrameLayout.LayoutParams(M, M))
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val i = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            content.setPadding(i.left, i.top, i.right, i.bottom); insets
        }
        setContentView(root)
        pendingPage = intent.getStringExtra("page_id")
        applyWallpaper(); applySnow(); route()
        if (b == null && pendingPage == null && prefs.getBoolean("splash", true)) showSplash()
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        pendingPage = i.getStringExtra("page_id")
        if (pendingPage != null) route()
    }

    override fun onResume() {
        super.onResume()
        ChatLog.appVisible = true
        ChatLog.listener = { runOnUiThread { refreshChat() } }
        ChatLog.streamListener = { m ->
            runOnUiThread {
                val b = rows[m]
                if (b != null) { val bottom = nearBottom(); renderBody(b, m); if (bottom) scrollDown() }
            }
        }
        refreshChat()
        startVideo()
        if (onPermissions && accessibilityOn()) route()   // вернулись из настроек, служба включена
    }

    override fun onPause() { super.onPause(); ChatLog.appVisible = false; ChatLog.listener = null; ChatLog.streamListener = null; stopVideo() }

    override fun onDestroy() { ui.cancel(); stopVideo(); super.onDestroy() }

    // ---------- что показывать ----------
    private fun route() {
        content.removeAllViews(); chat = null; body = null; onPermissions = false
        when {
            pendingPage != null -> showMain()
            !accessibilityOn() -> showPermissions()
            prefs.getString("wp", null) == null -> showWallpaperPicker()
            else -> showMain()
        }
    }

    // ---------- обои: чёрные, белые, фото, видео ----------
    private fun setWallpaper(kind: String) { prefs.edit().putString("wp", kind).apply(); applyWallpaper(); route() }

    private fun applyWallpaper() {
        val wp = prefs.getString("wp", "black")
        light = wp == "white"
        bg.setBackgroundColor(if (light) Color.WHITE else Color.BLACK)
        var frame: Bitmap? = null
        if (wp == "custom") frame = loadScaled(File(filesDir, "wallpaper.jpg"))
        if (wp == "video") frame = videoFrame(File(filesDir, "wallpaper.mp4"))
        bg.setImageBitmap(if (wp == "custom") frame else null)
        video.visibility = if (wp == "video") View.VISIBLE else View.GONE
        if (wp == "video") startVideo() else stopVideo()
        scrim.visibility = if (frame != null) View.VISIBLE else View.GONE
        WindowCompat.getInsetsController(window, bg).isAppearanceLightStatusBars = light
        rebuildBackdrop(frame)
        snow.flakeColor = if (light) Color.rgb(140, 165, 205) else Color.WHITE
    }

    private fun videoFrame(f: File): Bitmap? = try {
        if (!f.exists()) null else {
            val r = MediaMetadataRetriever()
            r.setDataSource(f.path)
            val b = r.getFrameAtTime(0)
            r.release()
            b
        }
    } catch (e: Exception) { null }

    private fun startVideo() {
        stopVideo()
        val f = File(filesDir, "wallpaper.mp4")
        if (prefs.getString("wp", "") != "video" || !f.exists() || !video.isAvailable) return
        val st = video.surfaceTexture ?: return
        try {
            val mp = MediaPlayer()
            mp.setDataSource(f.path)
            mp.setSurface(Surface(st))
            mp.isLooping = true
            mp.setVolume(0f, 0f)
            mp.setOnVideoSizeChangedListener { _, vw, vh -> fitVideo(vw, vh) }
            mp.setOnPreparedListener { it.start() }
            mp.prepareAsync()
            player = mp
        } catch (e: Exception) { player = null }
    }

    private fun stopVideo() {
        try { player?.release() } catch (e: Exception) { }
        player = null
    }

    /** Видео заполняет экран без полос (обрезка по краям) */
    private fun fitVideo(vw: Int, vh: Int) {
        val w = video.width.toFloat(); val h = video.height.toFloat()
        if (vw == 0 || vh == 0 || w == 0f || h == 0f) return
        val s = maxOf(w / vw, h / vh)
        video.setTransform(Matrix().apply { setScale(vw * s / w, vh * s / h, w / 2f, h / 2f) })
    }

    /** Размытая копия обоев (или кадра видео): под стеклянными кнопками настоящее матовое стекло */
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

    // ---------- снег и новогодняя заставка ----------
    private fun applySnow() {
        snow.visibility = if (prefs.getBoolean("snow_app", true)) View.VISIBLE else View.GONE
    }

    private fun showSplash() {
        if (splash != null) return
        val wv = WebView(c)
        wv.setBackgroundColor(Color.rgb(5, 6, 12))
        wv.settings.javaScriptEnabled = true
        wv.addJavascriptInterface(object {
            @android.webkit.JavascriptInterface
            fun done() { runOnUiThread { hideSplash() } }
        }, "Android")
        wv.setOnTouchListener { _, e -> if (e.action == android.view.MotionEvent.ACTION_UP) hideSplash(); true }
        wv.loadUrl("file:///android_asset/splash.html")
        root.addView(wv, FrameLayout.LayoutParams(M, M))
        splash = wv
        root.postDelayed({ hideSplash() }, 9000)   // страховка
    }

    private fun hideSplash() {
        val wv = splash ?: return
        splash = null
        wv.animate().alpha(0f).setDuration(450).withEndAction { root.removeView(wv); wv.destroy() }.start()
    }

    // ---------- общие мелочи ----------
    private fun dim() = Color.argb(130, if (light) 0 else 255, if (light) 0 else 255, if (light) 0 else 255)

    private fun label(t: String, sp: Float, bold: Boolean = false, alpha: Float = 1f) = TextView(c).apply {
        text = t; textSize = sp; setTextColor(Glass.fg(light)); this.alpha = alpha; gravity = Gravity.CENTER
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun column() = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(c.dp(28), c.dp(28), c.dp(28), c.dp(28))
    }

    private fun toast(t: String) = Toast.makeText(c, t, Toast.LENGTH_SHORT).show()

    // ---------- первый запуск: разрешения ----------
    private fun showPermissions() {
        onPermissions = true
        content.removeAllViews(); body = null; chat = null
        if (!prefs.getBoolean("redirected", false)) {
            // сразу перекидываем в настройки специальных возможностей
            prefs.edit().putBoolean("redirected", true).apply()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        val col = column()
        col.addView(ImageView(c).apply { setImageResource(R.drawable.ic_launcher_foreground) },
            LinearLayout.LayoutParams(c.dp(110), c.dp(110)))
        col.addView(label("Нужно разрешение", 26f, true))
        col.addView(label("GhostEyes управляет экраном через «Специальные возможности» Android. Включи службу GhostEyes и вернись сюда: приложение продолжит само.", 15f, alpha = 0.8f),
            LinearLayout.LayoutParams(W, W).apply { topMargin = c.dp(8) })
        fun row(title: String, ok: Boolean, btn: String, go: () -> Unit) {
            val r = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(16), c.dp(10), c.dp(10), c.dp(10)) }
            Glass.style(r, light, 22, false)
            r.addView(label(title, 15f).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(0, W, 1f).apply { marginEnd = c.dp(8) })
            if (ok) r.addView(ImageView(c).apply { setImageResource(R.drawable.ic_check); setColorFilter(Color.rgb(52, 199, 89)) },
                LinearLayout.LayoutParams(c.dp(28), c.dp(28)))
            else r.addView(Glass.button(c, btn, light).apply { textSize = 14f; setOnClickListener { go() } },
                LinearLayout.LayoutParams(W, c.dp(40)))
            col.addView(r, LinearLayout.LayoutParams(M, W).apply { topMargin = c.dp(10) })
        }
        row("1. Специальные возможности (обязательно)", false, "Включить") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        row("Пункт серый? Разреши ограниченные настройки: Приложения, GhostEyes, ⋮", false, "Открыть") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
        row("2. Микрофон (для голоса)", micOn(), "Разрешить") { askPerms.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) }
        row("3. Уведомления", notifOn(), "Разрешить") { askPerms.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) }
        col.addView(Glass.button(c, "Проверить", light).apply { setOnClickListener { route() } },
            LinearLayout.LayoutParams(M, c.dp(52)).apply { topMargin = c.dp(20) })
        content.addView(ScrollView(c).apply { isFillViewport = true; addView(col) }, FrameLayout.LayoutParams(M, M))
    }

    // ---------- выбор обоев ----------
    private fun showWallpaperPicker() {
        content.removeAllViews(); body = null; chat = null
        val col = column()
        col.addView(label("Выбери обои чата", 26f, true))
        val r1 = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        r1.addView(card("Чёрные", Color.BLACK, null) { setWallpaper("black") })
        r1.addView(card("Белые", Color.WHITE, null) { setWallpaper("white") })
        val r2 = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        r2.addView(card("Фото", null, R.drawable.ic_image) { pickImage.launch("image/*") })
        r2.addView(card("Видео", null, R.drawable.ic_play) { pickVideo.launch("video/*") })
        col.addView(r1, LinearLayout.LayoutParams(W, W).apply { topMargin = c.dp(24) })
        col.addView(r2, LinearLayout.LayoutParams(W, W).apply { topMargin = c.dp(12) })
        if (prefs.getString("wp", null) != null) {
            col.addView(Glass.button(c, "Назад", light).apply { setOnClickListener { route() } },
                LinearLayout.LayoutParams(c.dp(200), c.dp(48)).apply { topMargin = c.dp(20) })
        }
        content.addView(ScrollView(c).apply { isFillViewport = true; addView(col) }, FrameLayout.LayoutParams(M, M))
    }

    private fun card(title: String, color: Int?, icon: Int?, onClick: () -> Unit) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(c.dp(8), 0, c.dp(8), 0)
        val prev = FrameLayout(c)
        if (color != null) {
            prev.background = GradientDrawable().apply {
                setColor(color); cornerRadius = c.dp(22).toFloat(); setStroke(c.dp(2), Color.argb(120, 140, 140, 140))
            }
        } else {
            Glass.style(prev, light, 22, true)
            if (icon != null) prev.addView(ImageView(c).apply { setImageResource(icon); setColorFilter(Glass.fg(light)) },
                FrameLayout.LayoutParams(c.dp(36), c.dp(36), Gravity.CENTER))
        }
        addView(prev, LinearLayout.LayoutParams(c.dp(110), c.dp(150)))
        addView(label(title, 15f), LinearLayout.LayoutParams(W, W).apply { topMargin = c.dp(8) })
        setOnClickListener { onClick() }; Glass.press(this)
    }

    // ---------- главный экран: вкладки внизу ----------
    private fun showMain() {
        val shell = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val b = FrameLayout(c)
        body = b
        shell.addView(b, LinearLayout.LayoutParams(M, 0, 1f))
        shell.addView(buildTabBar(), LinearLayout.LayoutParams(M, W).apply { setMargins(c.dp(12), c.dp(4), c.dp(12), c.dp(10)) })
        content.addView(shell, FrameLayout.LayoutParams(M, M))
        selectTab(tab)
        pendingPage?.let { id -> pendingPage = null; openPage(id) }
        if (!prefs.getBoolean("asked", false)) {          // один раз просим микрофон и уведомления
            prefs.edit().putBoolean("asked", true).apply()
            if (!micOn() || !notifOn()) askPerms.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS))
        }
    }

    private fun buildTabBar(): LinearLayout {
        val bar = LinearLayout(c).apply { gravity = Gravity.CENTER; setPadding(c.dp(6), c.dp(4), c.dp(6), c.dp(4)) }
        Glass.style(bar, light, 30, true)
        tabItems.clear()
        val defs = listOf(
            Triple(R.drawable.ic_chat, "Чат", 0), Triple(R.drawable.ic_code, "HTML", 1),
            Triple(R.drawable.ic_grid, "Утилиты", 2), Triple(R.drawable.ic_key, "Ключ", 3),
            Triple(R.drawable.ic_sliders, "Настройки", 4)
        )
        defs.forEach { (icon, name, idx) ->
            val item = LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(0, c.dp(6), 0, c.dp(6))
            }
            val iv = ImageView(c).apply { setImageResource(icon) }
            val tv = TextView(c).apply { text = name; textSize = 11f; gravity = Gravity.CENTER }
            item.addView(iv, LinearLayout.LayoutParams(c.dp(24), c.dp(24)))
            item.addView(tv, LinearLayout.LayoutParams(W, W))
            item.isClickable = true
            item.setOnClickListener { selectTab(idx) }
            Glass.press(item)
            bar.addView(item, LinearLayout.LayoutParams(0, W, 1f))
            tabItems += Pair(iv, tv)
        }
        return bar
    }

    private fun selectTab(i: Int) {
        tab = i
        tabItems.forEachIndexed { k, (iv, tv) ->
            val col = if (k == i) ACCENT else Glass.fg(light)
            iv.setColorFilter(col); tv.setTextColor(col)
            iv.alpha = if (k == i) 1f else 0.7f; tv.alpha = if (k == i) 1f else 0.7f
        }
        val b = body ?: return
        b.removeAllViews(); chat = null
        when (i) {
            0 -> showChat()
            1 -> showHtml()
            2 -> tools().home()
            3 -> tools().keyPage()
            4 -> showSettings()
        }
    }

    private fun tools() = Tools(this, light, { v ->
        body?.removeAllViews(); body?.addView(v, FrameLayout.LayoutParams(M, M))
    }, { selectTab(0) })

    // ---------- вкладка «Чат» ----------
    private class Seg(val code: Boolean, val lang: String, val text: String)

    private fun setMicState(on: Boolean) {
        mic?.setColorFilter(if (on) Color.rgb(255, 69, 58) else Glass.fg(light))
    }

    private fun toggleVoice() {
        if (VoiceService.running) {
            stopService(Intent(c, VoiceService::class.java)); setMicState(false); toast("Голосовой режим выключен"); return
        }
        if (!micOn()) { askPerms.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)); return }
        startForegroundService(Intent(c, VoiceService::class.java)); setMicState(true)
        toast("Голосовой режим включён: скажи «Ghost Eyes» и команду")
    }

    /** Голосовой ввод: системное окно распознавания, текст попадает в строку ввода */
    private fun startSpeech() {
        val i = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Говори")
        try { speech.launch(i) } catch (e: Exception) { toast("На телефоне нет голосового ввода (нужно приложение Google)") }
    }

    private fun showPhotoLab(bmp: Bitmap) {
        content.removeAllViews(); body = null; chat = null
        PhotoLab(this, light, bmp, { v -> content.removeAllViews(); content.addView(v, FrameLayout.LayoutParams(M, M)) },
            { route() }).open()
    }

    private fun updatePending() {
        val p = pendingPhoto
        val d = pendingDoc
        pendingRow?.visibility = if (p == null && d == null) View.GONE else View.VISIBLE
        pendingThumb?.visibility = if (p != null) View.VISIBLE else View.GONE
        pendingThumb?.setImageBitmap(p)
        pendLabel?.text = if (d != null) "Файл: ${d.name}" else "Фото прикреплено. Задай вопрос или обработай его."
        pendEdit?.visibility = if (p != null) View.VISIBLE else View.GONE
    }

    private fun attachMenu() {
        android.app.AlertDialog.Builder(this).setItems(arrayOf("Фото", "Документ (txt, docx, pdf, код…)")) { _, i ->
            if (i == 0) pickPhoto.launch("image/*") else pickDoc.launch("*/*")
        }.show()
    }

    private fun showChat() {
        val col = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; setPadding(c.dp(12), c.dp(8), c.dp(12), c.dp(4))
        }
        val bar = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        // «Чаты»: хорошо заметная кнопка с названием текущего чата
        val chatsPill = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(14), 0, c.dp(14), 0); isClickable = true }
        Glass.style(chatsPill, light, 24, true)
        Glass.press(chatsPill)
        chatsPill.addView(ImageView(c).apply { setImageResource(R.drawable.ic_chats); setColorFilter(Glass.fg(light)) },
            LinearLayout.LayoutParams(c.dp(22), c.dp(22)))
        val title = TextView(c).apply {
            text = "Чаты"; textSize = 16f; setTextColor(Glass.fg(light)); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        titleBtn = title
        chatsPill.addView(title, LinearLayout.LayoutParams(0, W, 1f).apply { marginStart = c.dp(10) })
        chatsPill.setOnClickListener { showChats() }
        val newBtn = Glass.iconButton(c, R.drawable.ic_plus, light).apply {
            setOnClickListener { ChatLog.newChat(); refreshChat() }
        }
        val wpBtn = Glass.iconButton(c, R.drawable.ic_image, light).apply { setOnClickListener { showWallpaperPicker() } }
        bar.addView(chatsPill, LinearLayout.LayoutParams(0, c.dp(44), 1f).apply { marginEnd = c.dp(8) })
        bar.addView(newBtn, LinearLayout.LayoutParams(c.dp(44), c.dp(44)).apply { marginEnd = c.dp(8) })
        bar.addView(wpBtn, LinearLayout.LayoutParams(c.dp(44), c.dp(44)))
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

        val input = EditText(c).apply {
            hint = "Что сделать или о чём спросить?"; setHintTextColor(dim())
            setTextColor(Glass.fg(light)); maxLines = 4
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setPadding(c.dp(18), c.dp(12), c.dp(18), c.dp(12))
        }
        Glass.style(input, light, 26, false)
        inputField = input
        val sendView = Glass.iconButton(c, if (ChatLog.running) R.drawable.ic_stop else R.drawable.ic_send, light).apply {
            setOnClickListener { onSend(input) }
        }
        sendBtn = sendView

        // плашка с прикреплённым фото или документом
        val thumb = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val pl = TextView(c).apply { textSize = 13f; setTextColor(Glass.fg(light)) }
        val editBtn = Glass.button(c, "Обработать", light).apply {
            textSize = 14f; setOnClickListener { pendingPhoto?.let { showPhotoLab(it) } }
        }
        val dropBtn = Glass.iconButton(c, R.drawable.ic_close, light).apply {
            setOnClickListener { pendingPhoto = null; pendingDoc = null; updatePending() }
        }
        val prow = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
            setPadding(c.dp(10), c.dp(8), c.dp(8), c.dp(8))
        }
        Glass.style(prow, light, 22, false)
        prow.addView(thumb, LinearLayout.LayoutParams(c.dp(44), c.dp(44)).apply { marginEnd = c.dp(10) })
        prow.addView(pl, LinearLayout.LayoutParams(0, W, 1f).apply { marginEnd = c.dp(8) })
        prow.addView(editBtn, LinearLayout.LayoutParams(W, c.dp(40)).apply { marginEnd = c.dp(6) })
        prow.addView(dropBtn, LinearLayout.LayoutParams(c.dp(40), c.dp(40)))
        pendingRow = prow; pendingThumb = thumb; pendLabel = pl; pendEdit = editBtn; updatePending()
        col.addView(prow, LinearLayout.LayoutParams(M, W).apply { bottomMargin = c.dp(8) })

        val clipBtn = Glass.iconButton(c, R.drawable.ic_clip, light).apply { setOnClickListener { attachMenu() } }
        val pttBtn = Glass.iconButton(c, R.drawable.ic_mic, light).apply { setOnClickListener { startSpeech() } }
        val barIn = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        barIn.addView(clipBtn, LinearLayout.LayoutParams(c.dp(48), c.dp(48)).apply { marginEnd = c.dp(8) })
        barIn.addView(input, LinearLayout.LayoutParams(0, W, 1f).apply { marginEnd = c.dp(8) })
        barIn.addView(pttBtn, LinearLayout.LayoutParams(c.dp(48), c.dp(48)).apply { marginEnd = c.dp(8) })
        barIn.addView(sendView, LinearLayout.LayoutParams(c.dp(48), c.dp(48)))
        col.addView(barIn, LinearLayout.LayoutParams(M, W))
        body?.addView(col, FrameLayout.LayoutParams(M, M))
        refreshChat()
    }

    private fun suggestions(): View {
        val row = LinearLayout(c)
        listOf("Реши пример: 15% от 840", "Нарисуй кота в космосе", "Открой настройки", "Поставь таймер на 5 минут",
            "Сделай файл со списком покупок").forEach { t ->
            val b = Glass.button(c, t, light)
            b.textSize = 14f
            b.setOnClickListener { inputField?.setText(t); inputField?.setSelection(t.length) }
            row.addView(b, LinearLayout.LayoutParams(W, c.dp(40)).apply { marginEnd = c.dp(8) })
        }
        return HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(row) }
    }

    private fun nearBottom(): Boolean {
        val sv = scroll ?: return true
        val ch = sv.getChildAt(0) ?: return true
        return ch.bottom - (sv.height + sv.scrollY) < c.dp(160)
    }

    private fun scrollDown() { scroll?.post { scroll?.fullScroll(View.FOCUS_DOWN) } }

    private fun refreshChat() {
        val cv = chat ?: return
        cv.removeAllViews(); rows.clear()
        val msgs = ChatLog.messages
        if (msgs.isEmpty()) {
            addRow(ChatLog.Msg(false, "Привет! Добавь свой ключ ИИ на вкладке «Ключ» (бесплатно: aistudio.google.com). Дальше я отвечу на вопрос, решу пример, опишу фото или документ (скрепка слева), нарисую картинку, пришлю текстовый файл, напишу HTML-страницу или игру (вкладка HTML) и смогу управлять телефоном: «открой Телеграм и напиши @user привет», «поставь будильник на 7:30». Перед отправкой и оплатой я спрошу тебя."), false)
            cv.addView(suggestions(), LinearLayout.LayoutParams(M, W).apply { topMargin = c.dp(10) })
        }
        msgs.takeLast(100).forEach { addRow(it) }
        sendBtn?.setImageResource(if (ChatLog.running) R.drawable.ic_stop else R.drawable.ic_send)
        titleBtn?.text = "Чаты · " + ChatLog.current().title.take(16).ifBlank { "новый" }
        scrollDown()
    }

    // ---------- сообщение: текст, блоки кода, файлы и кнопки под ответом ----------
    private fun addRow(m: ChatLog.Msg, footer: Boolean = true) {
        val wrap = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        if (m.image != null) box.setPadding(c.dp(8), c.dp(8), c.dp(8), c.dp(8))
        else box.setPadding(c.dp(14), c.dp(10), c.dp(14), c.dp(10))
        val bodyView = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        box.addView(bodyView, LinearLayout.LayoutParams(W, W))
        renderBody(bodyView, m)
        Glass.style(box, light, 20, m.mine)
        wrap.addView(box, LinearLayout.LayoutParams(W, W))
        if (footer && !m.mine && !m.status) wrap.addView(footerRow(m), LinearLayout.LayoutParams(W, W))
        chat?.addView(wrap, LinearLayout.LayoutParams(W, W).apply {
            gravity = if (m.mine) Gravity.END else Gravity.START; topMargin = c.dp(6)
        })
        rows[m] = bodyView
    }

    private fun splitFences(s: String): List<Seg> {
        val out = mutableListOf<Seg>()
        var rest = s
        while (true) {
            val i = rest.indexOf("```")
            if (i < 0) { out += Seg(false, "", rest); break }
            out += Seg(false, "", rest.substring(0, i))
            val after = rest.substring(i + 3)
            val nl = after.indexOf('\n')
            val lang = if (nl >= 0) after.substring(0, nl).trim() else after.trim()
            val start = if (nl >= 0) nl + 1 else after.length
            val j = after.indexOf("```", start)
            if (j < 0) { out += Seg(true, lang, after.substring(start).trimEnd('\n')); break }
            out += Seg(true, lang, after.substring(start, j).trimEnd('\n'))
            rest = after.substring(j + 3)
        }
        return out
    }

    private fun renderBody(bodyView: LinearLayout, m: ChatLog.Msg) {
        bodyView.removeAllViews()
        val maxW = (resources.displayMetrics.widthPixels * 0.78).toInt()
        val img = m.image
        if (img != null) {
            val iv = ImageView(c).apply {
                setImageBitmap(img); adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER
                maxWidth = (resources.displayMetrics.widthPixels * 0.7).toInt()
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, c.dp(14).toFloat()) }
                }
                clipToOutline = true
                setOnClickListener { toast(if (Pics.save(c, img)) "Сохранено в галерею" else "Не удалось сохранить") }
            }
            bodyView.addView(iv, LinearLayout.LayoutParams(W, W))
        }
        m.file?.let { name ->
            bodyView.addView(label("Файл: $name", 13f, alpha = 0.8f).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(W, W))
        }
        splitFences(m.text).forEach { seg ->
            if (seg.code && seg.lang.startsWith("file:")) {
                bodyView.addView(fileCard(seg.lang.removePrefix("file:").trim().ifBlank { "file.txt" }, seg.text),
                    LinearLayout.LayoutParams(W, W).apply { topMargin = c.dp(6); bottomMargin = c.dp(2) })
            } else if (seg.code) {
                bodyView.addView(codeBlock(seg), LinearLayout.LayoutParams(W, W).apply { topMargin = c.dp(6); bottomMargin = c.dp(2) })
            } else if (seg.text.isNotBlank()) {
                bodyView.addView(TextView(c).apply {
                    text = seg.text.trim('\n'); textSize = if (m.status) 14f else 16f; setTextColor(Glass.fg(light))
                    maxWidth = maxW; setTextIsSelectable(true)
                }, LinearLayout.LayoutParams(W, W))
            }
        }
    }

    private val codeFg = Color.rgb(230, 237, 243)

    private fun darkBox() = GradientDrawable().apply {
        setColor(Color.argb(235, 24, 26, 32)); cornerRadius = c.dp(14).toFloat(); setStroke(c.dp(1), Color.argb(70, 255, 255, 255))
    }

    /** Блок кода с кнопкой «Копировать» */
    private fun codeBlock(seg: Seg): View {
        val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; background = darkBox() }
        val head = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(12), c.dp(2), c.dp(4), 0) }
        head.addView(TextView(c).apply {
            text = seg.lang.ifBlank { "код" }; textSize = 12f; setTextColor(Color.argb(170, 230, 237, 243))
        }, LinearLayout.LayoutParams(0, W, 1f))
        val copy = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(8), c.dp(6), c.dp(8), c.dp(6)); isClickable = true }
        copy.addView(ImageView(c).apply { setImageResource(R.drawable.ic_copy); setColorFilter(codeFg) }, LinearLayout.LayoutParams(c.dp(16), c.dp(16)))
        copy.addView(TextView(c).apply { text = "Копировать"; textSize = 12f; setTextColor(codeFg) },
            LinearLayout.LayoutParams(W, W).apply { marginStart = c.dp(4) })
        copy.setOnClickListener { Actions.copy(c, seg.text); toast("Код скопирован") }
        head.addView(copy)
        box.addView(head, LinearLayout.LayoutParams(M, W))
        box.addView(TextView(c).apply {
            text = seg.text; typeface = Typeface.MONOSPACE; textSize = 13f; setTextColor(codeFg)
            setPadding(c.dp(12), c.dp(2), c.dp(12), c.dp(10)); setTextIsSelectable(true)
            maxWidth = (resources.displayMetrics.widthPixels * 0.74).toInt()
        }, LinearLayout.LayoutParams(W, W))
        return box
    }

    /** Файл от ИИ: можно сохранить в «Загрузки» или переслать */
    private fun fileCard(name: String, text: String): View {
        val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; background = darkBox(); setPadding(c.dp(12), c.dp(10), c.dp(12), c.dp(10)) }
        val head = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(ImageView(c).apply { setImageResource(R.drawable.ic_file); setColorFilter(codeFg) }, LinearLayout.LayoutParams(c.dp(30), c.dp(30)))
        val info = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        info.addView(TextView(c).apply { this.text = name; textSize = 15f; setTextColor(codeFg); setTypeface(typeface, Typeface.BOLD) })
        val n = text.toByteArray().size
        info.addView(TextView(c).apply {
            this.text = if (n < 1024) "$n Б" else "%.1f КБ".format(n / 1024.0); textSize = 12f; setTextColor(Color.argb(170, 230, 237, 243))
        })
        head.addView(info, LinearLayout.LayoutParams(W, W).apply { marginStart = c.dp(10) })
        box.addView(head)
        val preview = text.lines().take(6).joinToString("\n").take(300)
        if (preview.isNotBlank()) box.addView(TextView(c).apply {
            this.text = preview; typeface = Typeface.MONOSPACE; textSize = 12f; setTextColor(Color.argb(190, 230, 237, 243))
            maxWidth = (resources.displayMetrics.widthPixels * 0.68).toInt(); maxLines = 6
        }, LinearLayout.LayoutParams(W, W).apply { topMargin = c.dp(8) })
        val row = LinearLayout(c)
        row.addView(Glass.button(c, "Сохранить", false, backdrop = false).apply {
            textSize = 14f
            setOnClickListener { toast(if (Files.save(c, name, text) != null) "Сохранено: Загрузки/GhostEyes" else "Не удалось сохранить") }
        }, LinearLayout.LayoutParams(0, c.dp(40), 1f).apply { marginEnd = c.dp(6) })
        row.addView(Glass.button(c, "Поделиться", false, backdrop = false).apply {
            textSize = 14f
            setOnClickListener { if (!Files.share(c, name, text)) toast("Не удалось поделиться") }
        }, LinearLayout.LayoutParams(0, c.dp(40), 1f))
        box.addView(row, LinearLayout.LayoutParams(M, W).apply { topMargin = c.dp(10) })
        return box
    }

    /** Кнопки под ответом: копировать, лайк, дизлайк, пожаловаться, поделиться; сколько думал ИИ */
    private fun footerRow(m: ChatLog.Msg): LinearLayout {
        val fg = Glass.fg(light)
        val row = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(2), c.dp(2), 0, 0) }
        fun btn(res: Int): ImageView = ImageView(c).apply {
            setImageResource(res); setColorFilter(fg); alpha = 0.6f
            setPadding(c.dp(7), c.dp(7), c.dp(7), c.dp(7)); isClickable = true
        }
        val copy = btn(R.drawable.ic_copy)
        val like = btn(R.drawable.ic_like)
        val dislike = btn(R.drawable.ic_dislike)
        val flag = btn(R.drawable.ic_flag)
        val share = btn(R.drawable.ic_share)
        fun paint() {
            like.setColorFilter(if (m.fb == 1) ACCENT else fg); like.alpha = if (m.fb == 1) 1f else 0.6f
            dislike.setColorFilter(if (m.fb == -1) ACCENT else fg); dislike.alpha = if (m.fb == -1) 1f else 0.6f
            flag.setColorFilter(if (m.reported) Color.rgb(255, 69, 58) else fg); flag.alpha = if (m.reported) 1f else 0.6f
        }
        paint()
        copy.setOnClickListener { Actions.copy(c, m.text); toast("Скопировано") }
        like.setOnClickListener { m.fb = if (m.fb == 1) 0 else 1; paint(); ChatLog.update(m, m.text) }
        dislike.setOnClickListener { m.fb = if (m.fb == -1) 0 else -1; paint(); ChatLog.update(m, m.text) }
        flag.setOnClickListener { reportDialog(m) }
        share.setOnClickListener {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, m.text), "Поделиться"))
        }
        listOf(copy, like, dislike, flag, share).forEach { row.addView(it, LinearLayout.LayoutParams(c.dp(36), c.dp(36))) }
        if (m.secs > 0f) {
            row.addView(TextView(c).apply {
                text = "думал " + (if (m.secs < 10f) "%.1f".format(m.secs) else "${m.secs.toInt()}") + " с"
                textSize = 12f; setTextColor(fg); alpha = 0.55f
            }, LinearLayout.LayoutParams(W, W).apply { marginStart = c.dp(6) })
        }
        return row
    }

    private fun reportDialog(m: ChatLog.Msg) {
        val items = arrayOf("Неверный или вводящий в заблуждение ответ", "Вредный или неприемлемый ответ", "Ответ не по теме", "Другое")
        android.app.AlertDialog.Builder(this).setTitle("Пожаловаться на ответ").setItems(items) { _, _ ->
            m.reported = true; ChatLog.update(m, m.text); toast("Спасибо, жалоба сохранена")
        }.setNegativeButton("Отмена", null).show()
    }

    private fun onSend(input: EditText) {
        if (ChatLog.running) { AgentService.instance?.stop(); return }
        val photo = pendingPhoto
        val doc = pendingDoc
        var task = input.text.toString().trim()
        if (task.isEmpty() && photo != null) task = "Опиши это фото"
        if (task.isEmpty() && doc != null) task = "Прочитай документ и кратко перескажи главное"
        if (task.isEmpty()) return
        input.setText(""); pendingPhoto = null; pendingDoc = null; updatePending()
        val svc = AgentService.instance
        if (svc == null) {
            ChatLog.add(true, task, photo)
            ChatLog.add(false, "Служба GhostEyes выключена. Включи её в специальных возможностях.").status = true
            return
        }
        svc.run(task, image = photo, doc = doc)
    }

    // ---------- вкладка «Настройки» ----------
    private fun switchRow(title: String, key: String, def: Boolean, onChange: () -> Unit = {}): View {
        val row = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(16), c.dp(10), c.dp(12), c.dp(10)) }
        Glass.style(row, light, 22, false)
        row.addView(label(title, 15f).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(0, W, 1f).apply { marginEnd = c.dp(8) })
        row.addView(Switch(c).apply {
            isChecked = prefs.getBoolean(key, def)
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(key, on).apply(); onChange() }
        })
        return row
    }

    private fun actionRow(title: String, go: () -> Unit): View {
        val row = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(16), c.dp(14), c.dp(16), c.dp(14)); isClickable = true }
        Glass.style(row, light, 22, false)
        row.addView(label(title, 15f).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(0, W, 1f))
        row.setOnClickListener { go() }
        Glass.press(row)
        return row
    }

    private fun addAccountDialog(done: () -> Unit) {
        val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(20), c.dp(8), c.dp(20), 0) }
        fun field(h: String, pass: Boolean = false): EditText = EditText(c).apply {
            hint = h
            inputType = if (pass) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT
            box.addView(this)
        }
        val s = field("Сервис (например: хостинг, Zoom, Яндекс)")
        val l = field("Логин или почта")
        val p = field("Пароль", true)
        android.app.AlertDialog.Builder(this).setTitle("Новый аккаунт").setView(box)
            .setPositiveButton("Сохранить") { _, _ ->
                if (s.text.isNotBlank()) {
                    Vault.put(c, Vault.Account(s.text.toString().trim(), l.text.toString().trim(), p.text.toString()))
                    done(); toast("Сохранено")
                }
            }.setNegativeButton("Отмена", null).show()
    }

    private fun showSettings() {
        val b = body ?: return
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(16), c.dp(8), c.dp(16), c.dp(8)) }
        col.addView(label("Настройки", 20f, true).apply { gravity = Gravity.START })
        fun add(v: View) = col.addView(v, LinearLayout.LayoutParams(M, W).apply { topMargin = c.dp(8) })
        add(switchRow("Уведомление, когда ответ готов", "notify", true))
        add(switchRow("Озвучивать ответы вслух", "tts", false))
        add(switchRow("Режим озвучки: рассказывать, что делаю", "narrate", false))
        add(actionRow("Скорость речи") {
            val opts = arrayOf("Медленно", "Обычно", "Быстро", "Очень быстро")
            val vals = intArrayOf(75, 100, 130, 160)
            android.app.AlertDialog.Builder(this).setTitle("Скорость речи").setItems(opts) { _, i ->
                prefs.edit().putInt("tts_rate", vals[i]).apply(); toast(opts[i])
            }.show()
        })
        add(switchRow("Новогодняя заставка при запуске", "splash", true))
        add(actionRow("Показать заставку сейчас") { showSplash() })
        add(switchRow("Снег в приложении", "snow_app", true) { applySnow() })
        add(switchRow("Снег поверх всех приложений", "snow_all", true) { AgentService.instance?.let { Extras.refresh(it) } })
        add(switchRow("Глаз на экране (моргает)", "eye", true) { AgentService.instance?.let { Extras.refresh(it) } })
        add(switchRow("Призрак ходит по экрану", "ghost", true) { AgentService.instance?.let { Extras.refresh(it) } })
        add(actionRow("Голосовой режим «Ghost Eyes» (вкл/выкл)") { toggleVoice() })
        add(actionRow("Сменить обои чата") { showWallpaperPicker() })
        add(actionRow("Специальные возможности Android") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        add(actionRow("Политика конфиденциальности") { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://ghosteyes-green.vercel.app/privacy"))) })
        add(actionRow("Удалить все чаты") {
            android.app.AlertDialog.Builder(this).setMessage("Удалить все чаты?").setPositiveButton("Удалить") { _, _ ->
                ChatLog.chats.map { it.id }.forEach { ChatLog.delete(it) }; toast("Чаты удалены")
            }.setNegativeButton("Отмена", null).show()
        })
        col.addView(label("Аккаунты для ИИ (только на телефоне, зашифрованы)", 16f, true).apply { gravity = Gravity.START },
            LinearLayout.LayoutParams(M, W).apply { topMargin = c.dp(18) })
        val accs = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        fun renderAccs() {
            accs.removeAllViews()
            val list = Vault.all(c)
            if (list.isEmpty()) accs.addView(label("Пока нет. ИИ видит только названия сервисов, а логин и пароль вводит приложение.", 14f, alpha = 0.6f).apply { gravity = Gravity.START })
            list.forEach { a ->
                val r = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(14), c.dp(6), c.dp(6), c.dp(6)) }
                Glass.style(r, light, 20, false)
                r.addView(label(a.service + "\n" + a.login, 14f).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(0, W, 1f))
                r.addView(Glass.iconButton(c, R.drawable.ic_close, light).apply {
                    setOnClickListener { Vault.remove(c, a.service); renderAccs() }
                }, LinearLayout.LayoutParams(c.dp(36), c.dp(36)))
                accs.addView(r, LinearLayout.LayoutParams(M, W).apply { topMargin = c.dp(6) })
            }
        }
        renderAccs()
        col.addView(accs, LinearLayout.LayoutParams(M, W).apply { topMargin = c.dp(6) })
        col.addView(Glass.button(c, "Добавить аккаунт", light).apply { setOnClickListener { addAccountDialog { renderAccs() } } },
            LinearLayout.LayoutParams(M, c.dp(48)).apply { topMargin = c.dp(8) })
        col.addView(label("Память: что ИИ помнит о тебе", 16f, true).apply { gravity = Gravity.START },
            LinearLayout.LayoutParams(M, W).apply { topMargin = c.dp(18) })
        val mem = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        fun renderMem() {
            mem.removeAllViews()
            val facts = Memory.all(c)
            if (facts.isEmpty()) mem.addView(label("Пока пусто. Скажи ИИ: «запомни, что…»", 14f, alpha = 0.6f).apply { gravity = Gravity.START })
            facts.forEachIndexed { i, f ->
                val r = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(14), c.dp(6), c.dp(6), c.dp(6)) }
                Glass.style(r, light, 20, false)
                r.addView(label(f, 14f).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(0, W, 1f))
                r.addView(Glass.iconButton(c, R.drawable.ic_close, light).apply {
                    setOnClickListener { Memory.remove(c, i); renderMem() }
                }, LinearLayout.LayoutParams(c.dp(36), c.dp(36)))
                mem.addView(r, LinearLayout.LayoutParams(M, W).apply { topMargin = c.dp(6) })
            }
        }
        renderMem()
        col.addView(mem, LinearLayout.LayoutParams(M, W).apply { topMargin = c.dp(6) })
        b.addView(ScrollView(c).apply { addView(col) }, FrameLayout.LayoutParams(M, M))
    }

    // ---------- список чатов ----------
    private fun showChats() {
        val b = body ?: return
        b.removeAllViews(); chat = null
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(16), c.dp(8), c.dp(16), c.dp(8)) }
        val head = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(Glass.iconButton(c, R.drawable.ic_back, light).apply { setOnClickListener { selectTab(0) } },
            LinearLayout.LayoutParams(c.dp(44), c.dp(44)))
        head.addView(label("Чаты", 20f, true).apply { gravity = Gravity.START },
            LinearLayout.LayoutParams(0, W, 1f).apply { marginStart = c.dp(12) })
        head.addView(Glass.iconButton(c, R.drawable.ic_plus, light).apply {
            setOnClickListener { ChatLog.newChat(); selectTab(0) }
        }, LinearLayout.LayoutParams(c.dp(44), c.dp(44)))
        col.addView(head, LinearLayout.LayoutParams(M, W))
        val list = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val curId = ChatLog.current().id
        ChatLog.chats.reversed().forEach { ch ->
            val row = LinearLayout(c).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(16), c.dp(6), c.dp(6), c.dp(6)); isClickable = true
            }
            Glass.style(row, light, 22, ch.id == curId)
            row.addView(label(ch.title, 16f).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(0, W, 1f))
            row.addView(Glass.iconButton(c, R.drawable.ic_close, light).apply {
                setOnClickListener { ChatLog.delete(ch.id); showChats() }
            }, LinearLayout.LayoutParams(c.dp(40), c.dp(40)))
            row.setOnClickListener { ChatLog.open(ch.id); selectTab(0) }
            list.addView(row, LinearLayout.LayoutParams(M, W).apply { topMargin = c.dp(8) })
        }
        col.addView(ScrollView(c).apply { addView(list) }, LinearLayout.LayoutParams(M, 0, 1f))
        b.addView(col, FrameLayout.LayoutParams(M, M))
    }

    // ---------- вкладка «HTML»: страницы, правка ИИ, значок на главном экране ----------
    private fun pagesDir() = File(filesDir, "pages").apply { mkdirs() }

    private fun pageList(): MutableList<Pair<String, String>> {
        val arr = try { org.json.JSONArray(prefs.getString("pages", "[]")) } catch (e: Exception) { org.json.JSONArray() }
        return MutableList(arr.length()) { i -> val o = arr.getJSONObject(i); o.getString("id") to o.getString("name") }
    }

    private fun savePageList(l: List<Pair<String, String>>) {
        val arr = org.json.JSONArray()
        l.forEach { arr.put(org.json.JSONObject().put("id", it.first).put("name", it.second)) }
        prefs.edit().putString("pages", arr.toString()).apply()
    }

    private fun savePage(id: String?, name: String, html: String): String {
        val pid = id ?: System.currentTimeMillis().toString()
        File(pagesDir(), "$pid.html").writeText(html)
        val l = pageList().filter { it.first != pid }.toMutableList()
        l.add(0, pid to name)
        savePageList(l)
        return pid
    }

    private fun pageHtml(id: String) = try { File(pagesDir(), "$id.html").readText() } catch (e: Exception) { "" }
    private fun pageName(id: String) = pageList().firstOrNull { it.first == id }?.second ?: "Страница"

    private fun deletePage(id: String) {
        File(pagesDir(), "$id.html").delete()
        savePageList(pageList().filter { it.first != id })
    }

    private fun titleOf(html: String) = Regex("<title>(.*?)</title>", RegexOption.IGNORE_CASE).find(html)
        ?.groupValues?.get(1)?.trim().orEmpty().ifBlank { "Страница" }.take(40)

    private fun safeName(n: String) = n.filter { it.isLetterOrDigit() || it == '_' || it == '-' || it == ' ' }
        .trim().replace(' ', '_').ifBlank { "page" }

    /** Значок страницы на главном экране: при нажатии она открывается в GhostEyes */
    private fun pinPage(id: String, name: String) {
        val intent = Intent(c, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra("page_id", id)
        val info = androidx.core.content.pm.ShortcutInfoCompat.Builder(c, "page_$id").setShortLabel(name.take(24))
            .setIcon(androidx.core.graphics.drawable.IconCompat.createWithResource(c, R.mipmap.ic_launcher))
            .setIntent(intent).build()
        val ok = androidx.core.content.pm.ShortcutManagerCompat.requestPinShortcut(c, info, null)
        toast(if (ok) "Подтверди значок на главном экране" else "Лаунчер не поддерживает значки на экране")
    }

    private fun askName(def: String, done: (String) -> Unit) {
        val e = EditText(c).apply { setText(def); setSelection(def.length); setPadding(c.dp(20), c.dp(12), c.dp(20), c.dp(12)) }
        android.app.AlertDialog.Builder(this).setTitle("Название страницы").setView(e)
            .setPositiveButton("Сохранить") { _, _ -> done(e.text.toString().trim().ifBlank { def }) }
            .setNegativeButton("Отмена", null).show()
    }

    private fun openPage(id: String) {
        val h = pageHtml(id)
        if (h.isBlank()) { toast("Страница не найдена"); return }
        currentPageId = id
        selectTab(1)
        showHtmlRun(h)
    }

    private fun pageMenu(id: String, name: String, refresh: () -> Unit) {
        android.app.AlertDialog.Builder(this).setTitle(name)
            .setItems(arrayOf("Запустить", "Поделиться файлом", "Значок на главный экран", "Удалить")) { _, i ->
                when (i) {
                    0 -> { currentPageId = id; showHtmlRun(pageHtml(id)) }
                    1 -> if (!Files.share(c, safeName(name) + ".html", pageHtml(id))) toast("Не удалось поделиться")
                    2 -> pinPage(id, name)
                    3 -> { deletePage(id); if (currentPageId == id) currentPageId = null; refresh() }
                }
            }.show()
    }

    private fun showHtml() {
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(16), c.dp(8), c.dp(16), c.dp(4)) }
        col.addView(label("HTML: создай и запусти", 20f, true).apply { gravity = Gravity.START })
        val ask = EditText(c).apply {
            hint = "Что создать? Например: игра змейка"; setHintTextColor(dim()); setTextColor(Glass.fg(light))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE; maxLines = 3
            setPadding(c.dp(16), c.dp(10), c.dp(16), c.dp(10))
        }
        Glass.style(ask, light, 22, false)
        col.addView(ask, LinearLayout.LayoutParams(M, W).apply { topMargin = c.dp(10) })
        val gen = Glass.button(c, "Создать с ИИ", light)
        col.addView(gen, LinearLayout.LayoutParams(M, c.dp(48)).apply { topMargin = c.dp(8) })
        val status = label("", 13f, alpha = 0.7f).apply { gravity = Gravity.START }
        col.addView(status, LinearLayout.LayoutParams(M, W).apply { topMargin = c.dp(6) })
        val code = EditText(c).apply {
            hint = "Или вставь свой HTML-код сюда"; setHintTextColor(dim()); setTextColor(Glass.fg(light))
            typeface = Typeface.MONOSPACE; textSize = 12f; gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setPadding(c.dp(14), c.dp(12), c.dp(14), c.dp(12))
            setText(prefs.getString("html", ""))
        }
        Glass.style(code, light, 18, false)

        // сохранённые страницы: нажать загрузить, удерживать меню (запустить, поделиться, значок на экран, удалить)
        val saved = pageList()
        if (saved.isNotEmpty()) {
            val chips = LinearLayout(c)
            saved.forEach { (id, name) ->
                val b = Glass.button(c, name, light)
                b.textSize = 14f
                b.setOnClickListener { currentPageId = id; code.setText(pageHtml(id)); status.text = "Загружено: $name" }
                b.setOnLongClickListener { pageMenu(id, name) { showHtml() }; true }
                chips.addView(b, LinearLayout.LayoutParams(W, c.dp(40)).apply { marginEnd = c.dp(8) })
            }
            col.addView(HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(chips) },
                LinearLayout.LayoutParams(M, W).apply { topMargin = c.dp(4) })
        }
        col.addView(code, LinearLayout.LayoutParams(M, 0, 1f).apply { topMargin = c.dp(8) })

        val actions = LinearLayout(c)
        val run = Glass.button(c, "Запустить", light)
        val save = Glass.button(c, "Сохранить", light)
        val clear = Glass.button(c, "Очистить", light)
        actions.addView(clear, LinearLayout.LayoutParams(0, c.dp(48), 1f).apply { marginEnd = c.dp(8) })
        actions.addView(save, LinearLayout.LayoutParams(0, c.dp(48), 1.2f).apply { marginEnd = c.dp(8) })
        actions.addView(run, LinearLayout.LayoutParams(0, c.dp(48), 1.6f))
        col.addView(actions, LinearLayout.LayoutParams(M, W).apply { topMargin = c.dp(8) })

        gen.setOnClickListener {
            val p = ask.text.toString().trim()
            if (p.isEmpty()) return@setOnClickListener
            val key = geminiKey()
            if (key.isBlank()) { status.text = "Сначала добавь ключ ИИ на вкладке «Ключ»"; return@setOnClickListener }
            status.text = "ИИ пишет код…"
            ui.launch {
                try {
                    val h = withContext(Dispatchers.IO) { Api.html(p, key) }
                    code.setText(h); prefs.edit().putString("html", h).apply()
                    currentPageId = null
                    status.text = "Готово. Нажми «Запустить»"
                } catch (e: Exception) {
                    status.text = ("Ошибка: " + e.message).take(140)
                }
            }
        }
        run.setOnClickListener {
            val h = code.text.toString()
            prefs.edit().putString("html", h).apply()
            if (h.isNotBlank()) showHtmlRun(h) else status.text = "Сначала создай или вставь код"
        }
        save.setOnClickListener {
            val h = code.text.toString()
            prefs.edit().putString("html", h).apply()
            if (h.isBlank()) { status.text = "Сначала создай или вставь код"; return@setOnClickListener }
            askName(currentPageId?.let { pageName(it) } ?: titleOf(h)) { n ->
                currentPageId = savePage(currentPageId, n, h); toast("Сохранено"); showHtml()
            }
        }
        clear.setOnClickListener { code.setText(""); currentPageId = null; prefs.edit().putString("html", "").apply() }
        body?.addView(col, FrameLayout.LayoutParams(M, M))
    }

    /** Запуск страницы. Внизу строка: попроси ИИ изменить страницу, и она обновится. */
    private fun showHtmlRun(html: String) {
        val b = body ?: return
        b.removeAllViews(); chat = null
        var cur = html
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(12), c.dp(8), c.dp(12), c.dp(4)) }
        val head = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(Glass.iconButton(c, R.drawable.ic_back, light).apply { setOnClickListener { selectTab(1) } },
            LinearLayout.LayoutParams(c.dp(44), c.dp(44)))
        head.addView(label("Запуск", 20f, true).apply { gravity = Gravity.START },
            LinearLayout.LayoutParams(0, W, 1f).apply { marginStart = c.dp(12) })
        val saveBtn = Glass.iconButton(c, R.drawable.ic_check, light).apply {
            setOnClickListener {
                askName(currentPageId?.let { pageName(it) } ?: titleOf(cur)) { n -> currentPageId = savePage(currentPageId, n, cur); toast("Сохранено") }
            }
        }
        val shareBtn = Glass.iconButton(c, R.drawable.ic_share, light).apply {
            setOnClickListener { if (!Files.share(c, safeName(titleOf(cur)) + ".html", cur)) toast("Не удалось поделиться") }
        }
        val pinBtn = Glass.iconButton(c, R.drawable.ic_home, light).apply {
            setOnClickListener {
                val id = currentPageId ?: savePage(null, titleOf(cur), cur).also { currentPageId = it }
                pinPage(id, pageName(id))
            }
        }
        head.addView(saveBtn, LinearLayout.LayoutParams(c.dp(44), c.dp(44)).apply { marginStart = c.dp(6) })
        head.addView(shareBtn, LinearLayout.LayoutParams(c.dp(44), c.dp(44)).apply { marginStart = c.dp(6) })
        head.addView(pinBtn, LinearLayout.LayoutParams(c.dp(44), c.dp(44)).apply { marginStart = c.dp(6) })
        col.addView(head, LinearLayout.LayoutParams(M, W))
        val wv = WebView(c)
        wv.settings.javaScriptEnabled = true
        wv.settings.allowFileAccess = false
        wv.settings.allowContentAccess = false
        wv.setBackgroundColor(Color.WHITE)
        wv.loadDataWithBaseURL(null, cur, "text/html", "UTF-8", null)
        col.addView(wv, LinearLayout.LayoutParams(M, 0, 1f).apply { topMargin = c.dp(8) })

        val status = label("", 12f, alpha = 0.7f).apply { gravity = Gravity.START }
        col.addView(status, LinearLayout.LayoutParams(M, W).apply { topMargin = c.dp(4) })
        val edit = EditText(c).apply {
            hint = "Попроси ИИ изменить страницу…"; setHintTextColor(dim()); setTextColor(Glass.fg(light))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE; maxLines = 3
            setPadding(c.dp(16), c.dp(10), c.dp(16), c.dp(10))
        }
        Glass.style(edit, light, 24, false)
        val send = Glass.iconButton(c, R.drawable.ic_send, light)
        send.setOnClickListener {
            val p = edit.text.toString().trim()
            if (p.isEmpty()) return@setOnClickListener
            val key = geminiKey()
            if (key.isBlank()) { status.text = "Сначала добавь ключ ИИ на вкладке «Ключ»"; return@setOnClickListener }
            status.text = "ИИ правит страницу…"
            ui.launch {
                try {
                    val h = withContext(Dispatchers.IO) { Api.html(p, key, cur) }
                    cur = h
                    wv.loadDataWithBaseURL(null, h, "text/html", "UTF-8", null)
                    prefs.edit().putString("html", h).apply()
                    currentPageId?.let { savePage(it, pageName(it), h) }
                    edit.setText(""); status.text = "Готово"
                } catch (e: Exception) {
                    status.text = ("Ошибка: " + e.message).take(120)
                }
            }
        }
        val bar = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        bar.addView(edit, LinearLayout.LayoutParams(0, W, 1f).apply { marginEnd = c.dp(8) })
        bar.addView(send, LinearLayout.LayoutParams(c.dp(48), c.dp(48)))
        col.addView(bar, LinearLayout.LayoutParams(M, W))
        b.addView(col, FrameLayout.LayoutParams(M, M))
    }
}
