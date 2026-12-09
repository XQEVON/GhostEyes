package com.example.agent

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** Маленькая панель управления поверх приложений: статус, «стоп» и ввод команды. Её можно перетаскивать. */
class Bar(
    private val ctx: Context,
    private val onStop: () -> Unit,
    private val onSubmit: (String) -> Unit
) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val prefs = ctx.getSharedPreferences("ghosteyes", Context.MODE_PRIVATE)
    private val h = Handler(Looper.getMainLooper())
    private var shown = false
    var typing = false
        private set

    private val status = TextView(ctx).apply {
        textSize = 12f; setTextColor(Color.WHITE); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        maxWidth = ctx.dp(150)
    }
    private val input = EditText(ctx).apply {
        hint = "Что дальше?"; setHintTextColor(Color.argb(150, 255, 255, 255)); setTextColor(Color.WHITE)
        textSize = 14f; maxLines = 2; minWidth = ctx.dp(190); maxWidth = ctx.dp(230)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        background = null; visibility = View.GONE
    }

    private fun mini(res: Int) = Glass.iconButton(ctx, res, false, backdrop = false).apply {
        setPadding(ctx.dp(8), ctx.dp(8), ctx.dp(8), ctx.dp(8))
    }

    private val stopBtn = mini(R.drawable.ic_stop)
    private val editBtn = mini(R.drawable.ic_pencil)
    private val sendBtn = mini(R.drawable.ic_send).apply { visibility = View.GONE }
    private val closeBtn = mini(R.drawable.ic_close).apply { visibility = View.GONE }
    private val hideTask = Runnable { if (!typing) hide() }

    private val row = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(ctx.dp(12), ctx.dp(3), ctx.dp(3), ctx.dp(3))
        background = GradientDrawable().apply {
            setColor(Color.argb(205, 18, 18, 22)); cornerRadius = ctx.dp(20).toFloat()
            setStroke(ctx.dp(1), Color.argb(110, 255, 255, 255))
        }
    }

    private val lp = WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
        gravity = Gravity.TOP or Gravity.START
        x = prefs.getInt("bar_x", ctx.dp(16)); y = prefs.getInt("bar_y", ctx.dp(72))
        if (Build.VERSION.SDK_INT >= 31) {
            flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            blurBehindRadius = 30
        }
    }

    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0
    private var savedX = 0
    private var savedY = 0

    init {
        val size = ctx.dp(34)
        row.addView(status, LinearLayout.LayoutParams(-2, -2))
        row.addView(input, LinearLayout.LayoutParams(-2, -2))
        row.addView(editBtn, LinearLayout.LayoutParams(size, size).apply { marginStart = ctx.dp(4) })
        row.addView(stopBtn, LinearLayout.LayoutParams(size, size).apply { marginStart = ctx.dp(2) })
        row.addView(sendBtn, LinearLayout.LayoutParams(size, size).apply { marginStart = ctx.dp(4) })
        row.addView(closeBtn, LinearLayout.LayoutParams(size, size).apply { marginStart = ctx.dp(2) })
        editBtn.setOnClickListener { startTyping() }
        stopBtn.setOnClickListener { onStop() }
        closeBtn.setOnClickListener { stopTyping() }
        sendBtn.setOnClickListener { submit() }
        // перетаскивание панели за любое место, кроме кнопок
        row.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; true }
                MotionEvent.ACTION_MOVE -> {
                    val dm = ctx.resources.displayMetrics
                    lp.x = (startX + (e.rawX - downX).toInt()).coerceIn(0, dm.widthPixels - row.width.coerceAtLeast(ctx.dp(80)))
                    lp.y = (startY + (e.rawY - downY).toInt()).coerceIn(0, dm.heightPixels - ctx.dp(80))
                    if (shown) wm.updateViewLayout(row, lp)
                    true
                }
                MotionEvent.ACTION_UP -> { prefs.edit().putInt("bar_x", lp.x).putInt("bar_y", lp.y).apply(); true }
                else -> false
            }
        }
    }

    fun show() {
        h.removeCallbacks(hideTask)
        if (shown) return
        status.text = "Работаю…"
        wm.addView(row, lp); shown = true
    }

    fun hide() {
        h.removeCallbacks(hideTask)
        if (!shown) return
        if (typing) stopTyping()
        wm.removeView(row); shown = false
    }

    fun setStatus(t: String) { if (shown) { h.removeCallbacks(hideTask); status.text = t } }

    fun finish(t: String) {
        if (!shown) return
        status.text = t
        h.removeCallbacks(hideTask); h.postDelayed(hideTask, 6000)
    }

    private fun startTyping() {
        typing = true
        status.visibility = View.GONE; editBtn.visibility = View.GONE; stopBtn.visibility = View.GONE
        input.visibility = View.VISIBLE; sendBtn.visibility = View.VISIBLE; closeBtn.visibility = View.VISIBLE
        // во время ввода панель поднимается вверх, чтобы клавиатура её не закрыла
        savedX = lp.x; savedY = lp.y
        lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        lp.x = ctx.dp(16); lp.y = ctx.dp(72)
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
        wm.updateViewLayout(row, lp)
        h.removeCallbacks(hideTask)
        input.requestFocus()
        h.postDelayed({
            (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }, 250)
    }

    private fun stopTyping() {
        typing = false
        (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(input.windowToken, 0)
        input.visibility = View.GONE; sendBtn.visibility = View.GONE; closeBtn.visibility = View.GONE
        status.visibility = View.VISIBLE; editBtn.visibility = View.VISIBLE; stopBtn.visibility = View.VISIBLE
        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        lp.x = savedX; lp.y = savedY
        if (shown) wm.updateViewLayout(row, lp)
    }

    private fun submit() {
        val t = input.text.toString().trim()
        input.setText("")
        stopTyping()
        if (t.isNotEmpty()) onSubmit(t)
    }
}
