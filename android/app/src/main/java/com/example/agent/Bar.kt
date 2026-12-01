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
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** Нижняя панель управления поверх любых приложений: статус, «стоп» и ввод следующей команды. */
class Bar(
    private val ctx: Context,
    private val onStop: () -> Unit,
    private val onSubmit: (String) -> Unit
) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val h = Handler(Looper.getMainLooper())
    private var shown = false
    var typing = false
        private set

    private val status = TextView(ctx).apply {
        textSize = 14f; setTextColor(Color.WHITE); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
    }
    private val input = EditText(ctx).apply {
        hint = "Что делать дальше?"; setHintTextColor(Color.argb(150, 255, 255, 255)); setTextColor(Color.WHITE)
        textSize = 15f; maxLines = 2
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        background = null; visibility = View.GONE
    }
    private val stopBtn = Glass.iconButton(ctx, R.drawable.ic_stop, false, backdrop = false)
    private val editBtn = Glass.iconButton(ctx, R.drawable.ic_pencil, false, backdrop = false)
    private val sendBtn = Glass.iconButton(ctx, R.drawable.ic_send, false, backdrop = false).apply { visibility = View.GONE }
    private val closeBtn = Glass.iconButton(ctx, R.drawable.ic_close, false, backdrop = false).apply { visibility = View.GONE }
    private val hideTask = Runnable { if (!typing) hide() }

    private val row = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(ctx.dp(16), ctx.dp(8), ctx.dp(8), ctx.dp(8))
        background = GradientDrawable().apply {
            setColor(Color.argb(205, 18, 18, 22)); cornerRadius = ctx.dp(30).toFloat()
            setStroke(ctx.dp(1), Color.argb(110, 255, 255, 255))
        }
    }

    private val lp = WindowManager.LayoutParams(-1, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
        gravity = Gravity.BOTTOM; y = ctx.dp(28); horizontalMargin = 0.04f
        if (Build.VERSION.SDK_INT >= 31) {
            flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            blurBehindRadius = 30
        }
    }

    init {
        val size = ctx.dp(42)
        row.addView(status, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(editBtn, LinearLayout.LayoutParams(size, size).apply { marginStart = ctx.dp(6) })
        row.addView(stopBtn, LinearLayout.LayoutParams(size, size).apply { marginStart = ctx.dp(6) })
        row.addView(sendBtn, LinearLayout.LayoutParams(size, size).apply { marginStart = ctx.dp(6) })
        row.addView(closeBtn, LinearLayout.LayoutParams(size, size).apply { marginStart = ctx.dp(6) })
        editBtn.setOnClickListener { startTyping() }
        stopBtn.setOnClickListener { onStop() }
        closeBtn.setOnClickListener { stopTyping() }
        sendBtn.setOnClickListener { submit() }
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
        // во время ввода панель уходит вверх, чтобы клавиатура её не закрыла
        lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        lp.gravity = Gravity.TOP; lp.y = ctx.dp(70)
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
        lp.gravity = Gravity.BOTTOM; lp.y = ctx.dp(28)
        if (shown) wm.updateViewLayout(row, lp)
    }

    private fun submit() {
        val t = input.text.toString().trim()
        input.setText("")
        stopTyping()
        if (t.isNotEmpty()) onSubmit(t)
    }
}
