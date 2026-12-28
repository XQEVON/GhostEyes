package com.example.agent

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager

/** Оформление поверх всех приложений: снег, ходящий призрак и моргающий глаз. Включается в настройках. */
object Extras {
    private var svcRef: AgentService? = null
    private var snow: SnowView? = null
    private var ghost: GhostView? = null
    private var eye: EyeView? = null
    private var eyeLp: WindowManager.LayoutParams? = null
    private var hidden = false       // пока агент работает, всё прячем, чтобы не попадать в скриншоты для ИИ

    private fun wm(s: AgentService) = s.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private fun layout(w: Int, h: Int, touchable: Boolean): WindowManager.LayoutParams {
        var f = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (!touchable) f = f or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        return WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, f, PixelFormat.TRANSLUCENT)
    }

    fun start(svc: AgentService) { svcRef = svc; refresh(svc) }

    fun stop() {
        val s = svcRef ?: return
        val w = wm(s)
        snow?.let { runCatching { w.removeView(it) } }
        ghost?.let { runCatching { w.removeView(it) } }
        eye?.let { runCatching { w.removeView(it) } }
        snow = null; ghost = null; eye = null; svcRef = null
    }

    /** Читает настройки и включает или выключает оформление */
    fun refresh(svc: AgentService) {
        svcRef = svc
        val p = svc.getSharedPreferences("ghosteyes", Context.MODE_PRIVATE)
        val w = wm(svc)
        val a = if (hidden) 0f else 1f

        if (p.getBoolean("snow_all", true)) {
            if (snow == null) {
                val v = SnowView(svc); v.alpha = a
                w.addView(v, layout(-1, -1, false)); snow = v
            }
        } else snow?.let { runCatching { w.removeView(it) }; snow = null }

        if (p.getBoolean("ghost", true)) {
            if (ghost == null) {
                val v = GhostView(svc); v.alpha = a
                val lp = layout(-1, svc.dp(70), false).apply { gravity = Gravity.BOTTOM; y = svc.dp(96) }
                w.addView(v, lp); ghost = v
            }
        } else ghost?.let { runCatching { w.removeView(it) }; ghost = null }

        if (p.getBoolean("eye", true)) {
            if (eye == null) addEye(svc, w, p.getInt("eye_x", -1), p.getInt("eye_y", svc.dp(190)))
        } else eye?.let { runCatching { w.removeView(it) }; eye = null }
    }

    private fun addEye(svc: AgentService, w: WindowManager, sx: Int, sy: Int) {
        val size = svc.dp(54)
        val v = EyeView(svc); v.alpha = if (hidden) 0f else 1f
        val lp = layout(size, size, true).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (sx >= 0) sx else svc.resources.displayMetrics.widthPixels - size - svc.dp(10)
            y = sy
        }
        var dx = 0f; var dy = 0f; var sX = 0; var sY = 0; var moved = false
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; sX = lp.x; sY = lp.y; moved = false; true }
                MotionEvent.ACTION_MOVE -> {
                    if (Math.abs(e.rawX - dx) + Math.abs(e.rawY - dy) > svc.dp(8)) moved = true
                    if (moved) {
                        val dm = svc.resources.displayMetrics
                        lp.x = (sX + (e.rawX - dx).toInt()).coerceIn(0, dm.widthPixels - size)
                        lp.y = (sY + (e.rawY - dy).toInt()).coerceIn(0, dm.heightPixels - size)
                        runCatching { w.updateViewLayout(view, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) svc.getSharedPreferences("ghosteyes", Context.MODE_PRIVATE).edit().putInt("eye_x", lp.x).putInt("eye_y", lp.y).apply()
                    else svc.startActivity(Intent(svc, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                    true
                }
                else -> false
            }
        }
        w.addView(v, lp); eye = v; eyeLp = lp
    }

    /** Агент работает: прячем оформление (чтобы не попасть в скриншот), закончил: показываем */
    fun state(svc: AgentService, working: Boolean, text: String) {
        hidden = working
        val a = if (working) 0f else 1f
        snow?.alpha = a; ghost?.alpha = a; eye?.alpha = a
        eye?.working = working
    }
}
