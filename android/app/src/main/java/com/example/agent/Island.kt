package com.example.agent

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.TextView

/** «Остров» вверху экрана у камеры, как Dynamic Island. Не перехватывает касания. */
class Island(private val ctx: Context) {
    companion object { const val IDLE_W = 120 }

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val h = Handler(Looper.getMainLooper())
    private var shown = false
    private var pulse: ObjectAnimator? = null
    private val toIdle = Runnable { idle() }

    private val pill = TextView(ctx).apply {
        gravity = Gravity.CENTER; textSize = 13f; setTextColor(Color.WHITE)
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        setPadding(ctx.dp(14), 0, ctx.dp(14), 0)
        background = GradientDrawable().apply {
            setColor(Color.BLACK); cornerRadius = ctx.dp(20).toFloat()
            setStroke(ctx.dp(1), Color.argb(60, 255, 255, 255))
        }
    }
    private val holder = FrameLayout(ctx).apply {
        addView(pill, FrameLayout.LayoutParams(ctx.dp(IDLE_W), ctx.dp(34), Gravity.CENTER_HORIZONTAL or Gravity.TOP))
    }

    fun show() {
        if (shown) return
        val lp = WindowManager.LayoutParams(-1, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP; y = ctx.dp(10)
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        wm.addView(holder, lp); shown = true; idle()
    }

    fun hide() { if (shown) { wm.removeView(holder); shown = false } }

    fun set(text: String, widthDp: Int, pulsing: Boolean = false) {
        h.removeCallbacks(toIdle)
        pill.text = text; resize(widthDp)
        pulse?.cancel(); pill.alpha = 1f
        if (pulsing) pulse = ObjectAnimator.ofFloat(pill, "alpha", 1f, 0.45f).apply {
            duration = 700; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE; start()
        }
    }

    fun flash(text: String, widthDp: Int, ms: Long) { set(text, widthDp); h.postDelayed(toIdle, ms) }

    fun idle() = set("◉", IDLE_W)

    private fun resize(dp: Int) {
        val lp = pill.layoutParams as FrameLayout.LayoutParams
        ValueAnimator.ofInt(lp.width, ctx.dp(dp)).apply {
            duration = 280; interpolator = OvershootInterpolator(0.9f)
            addUpdateListener { lp.width = it.animatedValue as Int; pill.layoutParams = lp }
        }.start()
    }
}
