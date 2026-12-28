package com.example.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.view.View
import kotlin.math.sin
import kotlin.random.Random

/** Падающий снег */
class SnowView(ctx: Context) : View(ctx) {
    var flakeColor = Color.WHITE
    private class Flake(var x: Float, var y: Float, val r: Float, val v: Float, val d: Float, val ph: Float)
    private val flakes = ArrayList<Flake>()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val den = ctx.resources.displayMetrics.density
    private var last = 0L
    private var t = 0f

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        flakes.clear()
        repeat(70) {
            flakes += Flake(Random.nextFloat() * w, Random.nextFloat() * h, (1f + Random.nextFloat() * 2.6f) * den,
                (28f + Random.nextFloat() * 50f) * den, (6f + Random.nextFloat() * 18f) * den, Random.nextFloat() * 6.28f)
        }
    }

    override fun onDraw(c: Canvas) {
        val now = System.nanoTime()
        val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceAtMost(0.05f)
        last = now; t += dt
        p.color = flakeColor
        for (f in flakes) {
            f.y += f.v * dt
            if (f.y > height + f.r) { f.y = -f.r; f.x = Random.nextFloat() * width }
            val x = f.x + sin(t * 0.9f + f.ph) * f.d
            p.alpha = (110 + f.r / den * 45).toInt().coerceIn(0, 255)
            c.drawCircle(x, f.y, f.r, p)
        }
        postInvalidateDelayed(33)
    }

    override fun onDetachedFromWindow() { last = 0L; super.onDetachedFromWindow() }
}

/** Глаз с аватарки в новогодней шапке: моргает и смотрит по сторонам */
class EyeView(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val h = Handler(Looper.getMainLooper())
    private var lid = 0f      // 0 открыт, 1 закрыт
    private var look = 0f
    var working = false
        set(v) { field = v; invalidate() }

    private val eye = Path().apply { moveTo(6f, 58f); quadTo(50f, 18f, 94f, 58f); quadTo(50f, 98f, 6f, 58f); close() }
    private val hat = Path().apply { moveTo(16f, 28f); quadTo(30f, -8f, 72f, 2f); quadTo(98f, 10f, 97f, 36f); lineTo(84f, 28f); close() }

    private val blinker = object : Runnable {
        override fun run() {
            ValueAnimator.ofFloat(0f, 1f, 0f).apply {
                duration = 170
                addUpdateListener { lid = it.animatedValue as Float; invalidate() }
            }.start()
            h.postDelayed(this, 2200L + Random.nextLong(3200))
        }
    }
    private val looker = object : Runnable {
        override fun run() {
            val to = (Random.nextFloat() * 2f - 1f) * 6f
            ValueAnimator.ofFloat(look, to).apply {
                duration = 450
                addUpdateListener { look = it.animatedValue as Float; invalidate() }
            }.start()
            h.postDelayed(this, 1800L + Random.nextLong(2600))
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        h.postDelayed(blinker, 1200); h.postDelayed(looker, 900)
    }

    override fun onDetachedFromWindow() {
        h.removeCallbacks(blinker); h.removeCallbacks(looker); super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        val s = width / 100f
        c.save(); c.scale(s, s)
        c.save(); c.scale(1f, 1f - 0.92f * lid, 50f, 58f)
        p.style = Paint.Style.FILL; p.color = Color.WHITE; c.drawPath(eye, p)
        c.save(); c.clipPath(eye)
        p.color = if (working) Color.rgb(67, 209, 122) else Color.rgb(61, 139, 255)
        c.drawCircle(50f + look, 58f, 17f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = Color.argb(160, 20, 60, 140)
        c.drawCircle(50f + look, 58f, 17f, p)
        p.style = Paint.Style.FILL; p.color = Color.rgb(10, 13, 28); c.drawCircle(50f + look, 58f, 8f, p)
        p.color = Color.WHITE; c.drawCircle(56f + look, 52f, 3.2f, p)
        c.restore()
        p.style = Paint.Style.STROKE; p.strokeWidth = 2.5f; p.color = Color.rgb(27, 33, 71); c.drawPath(eye, p)
        c.restore()
        // шапка Деда Мороза
        p.style = Paint.Style.FILL; p.color = Color.rgb(229, 57, 53); c.drawPath(hat, p)
        p.color = Color.WHITE
        c.drawRoundRect(12f, 24f, 88f, 37f, 6.5f, 6.5f, p)
        c.drawCircle(97f, 39f, 8f, p)
        c.restore()
    }
}

/** Призрак ходит вдоль нижнего края экрана (полоса, сквозь неё проходят нажатия) */
class GhostView(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val den = ctx.resources.displayMetrics.density
    private var x = 0f
    private var dir = 1f
    private var t = 0f
    private var last = 0L

    private val body = Path().apply {
        moveTo(20f, 88f); lineTo(20f, 46f); quadTo(20f, 10f, 50f, 10f); quadTo(80f, 10f, 80f, 46f); lineTo(80f, 88f)
        quadTo(73f, 98f, 66f, 88f); quadTo(58f, 78f, 50f, 88f); quadTo(42f, 98f, 34f, 88f); quadTo(27f, 78f, 20f, 88f); close()
    }
    private val hat = Path().apply { moveTo(28f, 18f); lineTo(72f, 18f); quadTo(66f, -4f, 46f, -2f); close() }

    override fun onDraw(c: Canvas) {
        val now = System.nanoTime()
        val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceAtMost(0.05f)
        last = now; t += dt
        val size = 46f * den
        val walking = (t % 10f) < 8f            // иногда останавливается
        if (walking) x += dir * 28f * den * dt
        if (x > width - size) { x = width - size; dir = -1f }
        if (x < 0f) { x = 0f; dir = 1f }
        val bob = if (walking) sin(t * 8f) * 2.5f * den else 0f
        val tilt = if (walking) sin(t * 8f) * 5f else 0f
        val s = size / 100f
        c.save()
        c.translate(x + size / 2f, height - size / 2f - 3f * den + bob)
        c.scale(dir * s, s)
        c.rotate(tilt)
        c.translate(-50f, -50f)
        p.style = Paint.Style.FILL
        p.color = Color.argb(235, 255, 255, 255); c.drawPath(body, p)
        p.color = Color.rgb(20, 28, 70)
        c.drawCircle(39f, 46f, 6f, p); c.drawCircle(61f, 46f, 6f, p)
        p.color = Color.WHITE
        c.drawCircle(41f, 44f, 2f, p); c.drawCircle(63f, 44f, 2f, p)
        p.color = Color.argb(150, 255, 140, 170)
        c.drawCircle(30f, 58f, 4f, p); c.drawCircle(70f, 58f, 4f, p)
        p.color = Color.rgb(20, 28, 70); c.drawOval(RectF(45f, 58f, 55f, 68f), p)
        p.color = Color.rgb(229, 57, 53); c.drawPath(hat, p)
        p.color = Color.WHITE
        c.drawRoundRect(24f, 16f, 76f, 26f, 5f, 5f, p)
        c.drawCircle(46f, -2f, 6f, p)
        c.restore()
        postInvalidateDelayed(33)
    }

    override fun onDetachedFromWindow() { last = 0L; super.onDetachedFromWindow() }
}
