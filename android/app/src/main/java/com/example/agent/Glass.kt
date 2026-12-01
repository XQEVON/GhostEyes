package com.example.agent

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.TextView

fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

/** Размытая копия обоев на весь экран: из неё стёкла «вырезают» свой кусок (настоящее матовое стекло). */
object GlassBackdrop {
    @Volatile var blurred: Bitmap? = null
    @Volatile var w = 0
    @Volatile var h = 0

    fun clear() { blurred = null }

    /** wallpaper == null: сплошной цвет, размывать нечего. darken: затемнение 0..255 (как у подложки обоев). */
    fun build(wallpaper: Bitmap?, screenW: Int, screenH: Int, darken: Int) {
        if (wallpaper == null || screenW <= 0 || screenH <= 0) { blurred = null; return }
        val sw = (screenW / 8).coerceAtLeast(8)
        val sh = (screenH / 8).coerceAtLeast(8)
        val small = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
        val c = Canvas(small)
        val s = maxOf(sw.toFloat() / wallpaper.width, sh.toFloat() / wallpaper.height)
        val dx = (sw - wallpaper.width * s) / 2f
        val dy = (sh - wallpaper.height * s) / 2f
        val m = Matrix().apply { postScale(s, s); postTranslate(dx, dy) }
        c.drawBitmap(wallpaper, m, Paint(Paint.FILTER_BITMAP_FLAG))
        if (darken > 0) c.drawColor(Color.argb(darken, 0, 0, 0))
        val px = IntArray(sw * sh)
        small.getPixels(px, 0, sw, 0, 0, sw, sh)
        repeat(3) { boxBlur(px, sw, sh, 3) }
        small.setPixels(px, 0, sw, 0, 0, sw, sh)
        w = screenW; h = screenH; blurred = small
    }

    private fun boxBlur(px: IntArray, w: Int, h: Int, r: Int) {
        val tmp = IntArray(px.size)
        pass(px, tmp, w, h, r, true)
        pass(tmp, px, w, h, r, false)
    }

    private fun at(line: Int, i: Int, w: Int, horiz: Boolean) = if (horiz) line * w + i else i * w + line

    private fun pass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horiz: Boolean) {
        val n = if (horiz) w else h
        val lines = if (horiz) h else w
        val div = 2 * r + 1
        for (l in 0 until lines) {
            var sr = 0; var sg = 0; var sb = 0
            for (i in -r..r) {
                val p = src[at(l, i.coerceIn(0, n - 1), w, horiz)]
                sr += (p shr 16) and 255; sg += (p shr 8) and 255; sb += p and 255
            }
            for (i in 0 until n) {
                dst[at(l, i, w, horiz)] = (255 shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val a = src[at(l, minOf(i + r + 1, n - 1), w, horiz)]
                val b = src[at(l, maxOf(i - r, 0), w, horiz)]
                sr += ((a shr 16) and 255) - ((b shr 16) and 255)
                sg += ((a shr 8) and 255) - ((b shr 8) and 255)
                sb += (a and 255) - (b and 255)
            }
        }
    }
}

/** Стеклянный фон: размытые обои под элементом + тонировка + блик + светящаяся кромка. */
class GlassDrawable(
    private val view: View,
    private val radiusPx: Float,
    private val light: Boolean,
    private val strong: Boolean,
    private val backdrop: Boolean
) : Drawable() {
    private val density = view.resources.displayMetrics.density
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.6f) })
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.3f * density }
    private val clip = Path()
    private val rimPath = Path()
    private val box = RectF()
    private val dst = RectF()
    private val loc = IntArray(2)

    override fun onBoundsChange(b: Rect) {
        box.set(b)
        val r = minOf(radiusPx, minOf(b.width(), b.height()) / 2f)
        clip.reset(); clip.addRoundRect(box, r, r, Path.Direction.CW)
        val half = rim.strokeWidth / 2f
        val inner = RectF(box).apply { inset(half, half) }
        rimPath.reset(); rimPath.addRoundRect(inner, r - half, r - half, Path.Direction.CW)
        val t = if (light) 0 else 255
        fill.shader = LinearGradient(0f, box.top, 0f, box.bottom,
            Color.argb(if (strong) 78 else 50, t, t, t), Color.argb(if (strong) 34 else 16, t, t, t), Shader.TileMode.CLAMP)
        sheen.shader = LinearGradient(0f, box.top, 0f, box.top + box.height() * 0.55f,
            Color.argb(if (light) 0 else 46, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        rim.shader = LinearGradient(box.left, box.top, box.right, box.bottom,
            intArrayOf(Color.argb(if (light) 110 else 190, t, t, t),
                Color.argb(if (light) 20 else 30, t, t, t),
                Color.argb(if (light) 70 else 120, t, t, t)),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
    }

    override fun draw(c: Canvas) {
        val bmp = GlassBackdrop.blurred
        if (backdrop && bmp != null && GlassBackdrop.w > 0) {
            view.getLocationInWindow(loc)
            c.save()
            c.clipPath(clip)
            c.translate(-loc[0].toFloat(), -loc[1].toFloat())
            dst.set(0f, 0f, GlassBackdrop.w.toFloat(), GlassBackdrop.h.toFloat())
            c.drawBitmap(bmp, null, dst, bmpPaint)
            c.restore()
        }
        c.drawPath(clip, fill)
        c.drawPath(clip, sheen)
        c.drawPath(rimPath, rim)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

object Glass {
    fun fg(light: Boolean) = if (light) Color.BLACK else Color.WHITE

    /** Делает стеклянный фон у view. backdrop=false — для окон поверх других приложений. */
    fun style(v: View, light: Boolean, radiusDp: Int = 24, strong: Boolean = false, backdrop: Boolean = true) {
        v.background = GlassDrawable(v, v.context.dp(radiusDp).toFloat(), light, strong, backdrop)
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

    fun button(ctx: Context, text: String, light: Boolean, round: Boolean = false, backdrop: Boolean = true): TextView =
        TextView(ctx).apply {
            this.text = text; gravity = Gravity.CENTER; textSize = if (round) 20f else 17f
            setTextColor(fg(light)); isClickable = true
            setPadding(ctx.dp(16), 0, ctx.dp(16), 0)
            style(this, light, if (round) 30 else 24, true, backdrop)
            press(this)
        }

    /** Круглая стеклянная кнопка с настоящей иконкой (векторной картинкой) */
    fun iconButton(ctx: Context, res: Int, light: Boolean, backdrop: Boolean = true): ImageView =
        ImageView(ctx).apply {
            setImageResource(res); setColorFilter(fg(light))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(ctx.dp(11), ctx.dp(11), ctx.dp(11), ctx.dp(11))
            isClickable = true
            style(this, light, 30, true, backdrop)
            press(this)
        }
}
