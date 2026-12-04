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
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val i = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            content.setPadding(i.left, i.top, i.right, i.bottom); insets
        }
        setContentView(root)
        applyWallpaper(); route()
    }

    override fun onResume() {
        super.onResume()
        ChatLog.listener = { runOnUiThread { refreshChat() } }
        refreshChat()
        startVideo()
        if (onPermissions && accessibilityOn()) route()   // вернулись из настроек, служба включена
    }

    override fun onPause() { super.onPause(); ChatLog.listener = null; stopVideo() }

    override fun onDestroy() { ui.cancel(); stopVideo(); super.onDestroy() }

    // ---------- что показывать ----------
    private fun route() {
        content.removeAllViews(); chat = null; body = null; onPermissions = false
        when {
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
            Triple(R.drawable.ic_grid, "Инструменты", 2), Triple(R.drawable.ic_key, "Ключ", 3)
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
        }
    }

    private fun tools() = Tools(this, light, { v ->
        body?.removeAllViews(); body?.addView(v, FrameLayout.LayoutParams(M, M))
    }, { selectTab(0) })

    // ---------- вкладка «Чат» ----------
    private fun setMicState(on: Boolean) {
        mic?.setColorFilter(if (on) Color.rgb(255, 69, 58) else Glass.fg(light))
    }

    private fun toggleVoice() {
        if (VoiceService.running) {
            stopService(Intent(c, VoiceService::class.java)); setMicState(false); return
        }
        if (!micOn()) { askPerms.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)); return }
        startForegroundService(Intent(c, VoiceService::class.java)); setMicState(true)
        ChatLog.add(false, "Голосовой режим включён. Скажи «Ghost Eyes» и команду.")
    }

    private fun showPhotoLab(bmp: Bitmap) {
        content.removeAllViews(); body = null; chat = null
        PhotoLab(this, light, bmp, { v -> content.removeAllViews(); content.addView(v, FrameLayout.LayoutParams(M, M)) },
            { route() }).open()
    }

    private fun updatePending() {
        val p = pendingPhoto
        pendingRow?.visibility = if (p == null) View.GONE else View.VISIBLE
        pendingThumb?.setImageBitmap(p)
    }

    private fun showChat() {
        val col = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; setPadding(c.dp(12), c.dp(8), c.dp(12), c.dp(4))
        }
        val bar = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        val wpBtn = Glass.iconButton(c, R.drawable.ic_image, light).apply { setOnClickListener { showWallpaperPicker() } }
        val title = Glass.button(c, "GhostEyes", light).apply { setOnClickListener { showChats() } }
        titleBtn = title
        val newBtn = Glass.iconButton(c, R.drawable.ic_plus, light).apply {
            setOnClickListener { ChatLog.newChat(); refreshChat() }
        }
        val micBtn = Glass.iconButton(c, R.drawable.ic_mic, light).apply { setOnClickListener { toggleVoice() } }
        mic = micBtn; setMicState(VoiceService.running)
        val setBtn = Glass.iconButton(c, R.drawable.ic_sliders, light).apply {
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        bar.addView(wpBtn, LinearLayout.LayoutParams(c.dp(44), c.dp(44)))
        bar.addView(title, LinearLayout.LayoutParams(0, c.dp(44), 1f).apply { marginStart = c.dp(8); marginEnd = c.dp(8) })
        bar.addView(newBtn, LinearLayout.LayoutParams(c.dp(44), c.dp(44)).apply { marginEnd = c.dp(8) })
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

        val thumb = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val pendLabel = TextView(c).apply {
            text = "Фото прикреплено. Задай вопрос или обработай его."; textSize = 13f; setTextColor(Glass.fg(light))
        }
        val editBtn = Glass.button(c, "Обработать", light).apply {
            textSize = 14f; setOnClickListener { pendingPhoto?.let { showPhotoLab(it) } }
        }
        val dropBtn = Glass.iconButton(c, R.drawable.ic_close, light).apply {
            setOnClickListener { pendingPhoto = null; updatePending() }
        }
        val prow = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
            setPadding(c.dp(10), c.dp(8), c.dp(8), c.dp(8))
        }
        Glass.style(prow, light, 22, false)
        prow.addView(thumb, LinearLayout.LayoutParams(c.dp(44), c.dp(44)))
        prow.addView(pendLabel, LinearLayout.LayoutParams(0, W, 1f).apply { marginStart = c.dp(10); marginEnd = c.dp(8) })
        prow.addView(editBtn, LinearLayout.LayoutParams(W, c.dp(40)).apply { marginEnd = c.dp(6) })
        prow.addView(dropBtn, LinearLayout.LayoutParams(c.dp(40), c.dp(40)))
        pendingRow = prow; pendingThumb = thumb; updatePending()
        col.addView(prow, LinearLayout.LayoutParams(M, W).apply { bottomMargin = c.dp(8) })

        val clipBtn = Glass.iconButton(c, R.drawable.ic_clip, light).apply { setOnClickListener { pickPhoto.launch("image/*") } }
        val barIn = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        barIn.addView(clipBtn, LinearLayout.LayoutParams(c.dp(48), c.dp(48)).apply { marginEnd = c.dp(8) })
        barIn.addView(input, LinearLayout.LayoutParams(0, W, 1f).apply { marginEnd = c.dp(8) })
        barIn.addView(sendView, LinearLayout.LayoutParams(c.dp(48), c.dp(48)))
        col.addView(barIn, LinearLayout.LayoutParams(M, W))
        body?.addView(col, FrameLayout.LayoutParams(M, M))
        refreshChat()
    }

    private fun suggestions(): View {
        val row = LinearLayout(c)
        listOf("Реши пример: 15% от 840", "Нарисуй кота в космосе", "Открой настройки", "Поставь таймер на 5 минут").forEach { t ->
            val b = Glass.button(c, t, light)
            b.textSize = 14f
            b.setOnClickListener { inputField?.setText(t); inputField?.setSelection(t.length) }
            row.addView(b, LinearLayout.LayoutParams(W, c.dp(40)).apply { marginEnd = c.dp(8) })
        }
        return HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(row) }
    }

    private fun refreshChat() {
        val cv = chat ?: return
        cv.removeAllViews()
        val msgs = ChatLog.messages
        if (msgs.isEmpty()) {
            bubble(false, "Привет! Добавь свой ключ ИИ на вкладке «Ключ» (бесплатно: aistudio.google.com). Дальше я отвечу на вопрос, решу пример, опишу фото (скрепка слева), нарисую картинку, напишу HTML-страницу или игру (вкладка HTML) и смогу управлять телефоном: «открой Телеграм и напиши @user привет», «поставь будильник на 7:30». Перед отправкой и оплатой я спрошу тебя.")
            cv.addView(suggestions(), LinearLayout.LayoutParams(M, W).apply { topMargin = c.dp(10) })
        }
        msgs.takeLast(100).forEach { bubble(it.mine, it.text, it.image) }
        sendBtn?.setImageResource(if (ChatLog.running) R.drawable.ic_stop else R.drawable.ic_send)
        titleBtn?.text = ChatLog.current().title.take(18).ifBlank { "GhostEyes" }
    }

    private fun bubble(mine: Boolean, text: String, image: Bitmap? = null) {
        val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        if (image != null) {
            box.setPadding(c.dp(8), c.dp(8), c.dp(8), c.dp(8))
            val iv = ImageView(c).apply {
                setImageBitmap(image); adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER
                maxWidth = (resources.displayMetrics.widthPixels * 0.7).toInt()
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, c.dp(14).toFloat()) }
                }
                clipToOutline = true
                setOnClickListener { toast(if (Pics.save(c, image)) "Сохранено в галерею" else "Не удалось сохранить") }
            }
            box.addView(iv, LinearLayout.LayoutParams(W, W))
        } else {
            box.setPadding(c.dp(14), c.dp(10), c.dp(14), c.dp(10))
        }
        if (text.isNotEmpty()) {
            box.addView(TextView(c).apply {
                this.text = text; textSize = 16f; setTextColor(Glass.fg(light))
                maxWidth = (resources.displayMetrics.widthPixels * 0.78).toInt()
            }, LinearLayout.LayoutParams(W, W).apply { if (image != null) topMargin = c.dp(6) })
            box.setOnLongClickListener { Actions.copy(c, text); toast("Скопировано"); true }   // долгое нажатие копирует текст
        }
        Glass.style(box, light, 20, mine)
        chat?.addView(box, LinearLayout.LayoutParams(W, W).apply {
            gravity = if (mine) Gravity.END else Gravity.START; topMargin = c.dp(6)
        })
        scroll?.post { scroll?.fullScroll(View.FOCUS_DOWN) }
    }

    private fun onSend(input: EditText) {
        if (ChatLog.running) { AgentService.instance?.stop(); return }
        val photo = pendingPhoto
        var task = input.text.toString().trim()
        if (task.isEmpty() && photo != null) task = "Опиши это фото"
        if (task.isEmpty()) return
        input.setText(""); pendingPhoto = null; updatePending()
        val svc = AgentService.instance
        if (svc == null) {
            ChatLog.add(true, task, photo)
            ChatLog.add(false, "Служба GhostEyes выключена. Включи её в специальных возможностях (кнопка настроек сверху).")
            return
        }
        svc.run(task, image = photo)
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

    // ---------- вкладка «HTML»: создать и запустить ----------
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
        col.addView(code, LinearLayout.LayoutParams(M, 0, 1f).apply { topMargin = c.dp(8) })
        val actions = LinearLayout(c)
        val run = Glass.button(c, "Запустить", light)
        val clear = Glass.button(c, "Очистить", light)
        actions.addView(clear, LinearLayout.LayoutParams(0, c.dp(48), 1f).apply { marginEnd = c.dp(8) })
        actions.addView(run, LinearLayout.LayoutParams(0, c.dp(48), 2f))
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
        clear.setOnClickListener { code.setText(""); prefs.edit().putString("html", "").apply() }
        body?.addView(col, FrameLayout.LayoutParams(M, M))
    }

    private fun showHtmlRun(html: String) {
        val b = body ?: return
        b.removeAllViews(); chat = null
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(12), c.dp(8), c.dp(12), c.dp(4)) }
        val head = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(Glass.iconButton(c, R.drawable.ic_back, light).apply { setOnClickListener { selectTab(1) } },
            LinearLayout.LayoutParams(c.dp(44), c.dp(44)))
        head.addView(label("Запуск", 20f, true).apply { gravity = Gravity.START },
            LinearLayout.LayoutParams(0, W, 1f).apply { marginStart = c.dp(12) })
        col.addView(head, LinearLayout.LayoutParams(M, W))
        val wv = WebView(c)
        wv.settings.javaScriptEnabled = true
        wv.settings.allowFileAccess = false
        wv.settings.allowContentAccess = false
        wv.setBackgroundColor(Color.WHITE)
        wv.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        col.addView(wv, LinearLayout.LayoutParams(M, 0, 1f).apply { topMargin = c.dp(8) })
        b.addView(col, FrameLayout.LayoutParams(M, M))
    }
}
