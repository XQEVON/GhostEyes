package com.example.agent

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.TextView

fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

/** Стеклянный стиль в духе iOS. light=true — светлая тема (белые обои). */
object Glass {
    fun fg(light: Boolean) = if (light) Color.BLACK else Color.WHITE

    fun bg(ctx: Context, light: Boolean, radiusDp: Int = 24, strong: Boolean = false): GradientDrawable {
        val c = if (light) 0 else 255
        val a1 = if (strong) 95 else 60
        val a2 = if (strong) 50 else 22
        return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.argb(a1, c, c, c), Color.argb(a2, c, c, c))).apply {
            cornerRadius = ctx.dp(radiusDp).toFloat()
            setStroke(ctx.dp(1), Color.argb(if (light) 45 else 110, c, c, c))
        }
    }

    /** Лёгкое «вдавливание» при нажатии */
    fun press(v: View) {
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.95f).scaleY(0.95f).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
            }
            false
        }
    }

    fun button(ctx: Context, text: String, light: Boolean, round: Boolean = false): TextView =
        TextView(ctx).apply {
            this.text = text; gravity = Gravity.CENTER; textSize = if (round) 20f else 17f
            setTextColor(fg(light)); isClickable = true
            background = bg(ctx, light, if (round) 30 else 24, strong = true)
            setPadding(ctx.dp(16), 0, ctx.dp(16), 0)
            press(this)
        }
}
