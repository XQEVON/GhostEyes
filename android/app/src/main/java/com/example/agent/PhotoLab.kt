package com.example.agent

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.net.Uri
import android.provider.MediaStore
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import java.io.ByteArrayOutputStream

/** Работа с фотографиями: загрузка, сжатие для ИИ, сохранение в галерею */
object Pics {
    fun load(ctx: Context, uri: Uri, maxSide: Int = 1600): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var s = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (s * 2) >= maxSide) s *= 2
        val bmp = ctx.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s })
        }
        val orient = ctx.contentResolver.openInputStream(uri)?.use {
            android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)
        } ?: 1
        val rot = when (orient) {
            6 -> 90f
            3 -> 180f
            8 -> 270f
            else -> 0f
        }
        if (bmp != null && rot != 0f)
            Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rot) }, true)
        else bmp
    } catch (e: Exception) { null }

    /** Сжимает фото для отправки ИИ */
    fun toB64(bmp: Bitmap, maxSide: Int = 1024, quality: Int = 80): String {
        val k = maxSide.toFloat() / maxOf(bmp.width, bmp.height)
        val b = if (k < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt(), (bmp.height * k).toInt(), true) else bmp
        val out = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    /** Сохраняет в галерею (Pictures/GhostEyes), разрешений не нужно */
    fun save(ctx: Context, bmp: Bitmap): Boolean = try {
        val v = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "GhostEyes_${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/GhostEyes")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)
        if (uri == null) false else {
            ctx.contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            true
        }
    } catch (e: Exception) { false }
}

/** Бесплатный редактор фото на телефоне: фильтры, поворот, размытие, виньетка, сохранение. */
class PhotoLab(
    private val a: AppCompatActivity,
    private val light: Boolean,
    private val original: Bitmap,
    private val show: (View) -> Unit,
    private val exit: () -> Unit
) {
    private var cur: Bitmap = original
    private val fg = Glass.fg(light)
    private val preview = ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_CENTER }

    private fun edit(f: (Bitmap) -> Bitmap) { cur = f(cur); preview.setImageBitmap(cur) }

    private fun cm(vararg v: Float) = ColorMatrix(v)

    private val bw = ColorMatrix().apply { setSaturation(0f) }
    private val vivid = ColorMatrix().apply { setSaturation(1.6f) }
    private val sepia = cm(0.393f, 0.769f, 0.189f, 0f, 0f, 0.349f, 0.686f, 0.168f, 0f, 0f,
        0.272f, 0.534f, 0.131f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
    private val warm = cm(1.12f, 0f, 0f, 0f, 6f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0.88f, 0f, -6f, 0f, 0f, 0f, 1f, 0f)
    private val cool = cm(0.88f, 0f, 0f, 0f, -6f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1.12f, 0f, 6f, 0f, 0f, 0f, 1f, 0f)
    private val invert = cm(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f)

    private fun contrast(c: Float): ColorMatrix {
        val t = (-0.5f * c + 0.5f) * 255f
        return cm(c, 0f, 0f, 0f, t, 0f, c, 0f, 0f, t, 0f, 0f, c, 0f, t, 0f, 0f, 0f, 1f, 0f)
    }

    private fun bright(d: Float) = cm(1f, 0f, 0f, 0f, d, 0f, 1f, 0f, 0f, d, 0f, 0f, 1f, 0f, d, 0f, 0f, 0f, 1f, 0f)

    private fun filter(m: ColorMatrix): (Bitmap) -> Bitmap = { src ->
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val p = Paint()
        p.colorFilter = ColorMatrixColorFilter(m)
        Canvas(out).drawBitmap(src, 0f, 0f, p)
        out
    }

    private fun blur(src: Bitmap): Bitmap {
        val small = Bitmap.createScaledBitmap(src, maxOf(src.width / 12, 1), maxOf(src.height / 12, 1), true)
        return Bitmap.createScaledBitmap(small, src.width, src.height, true)
    }

    private fun vignette(src: Bitmap): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val r = maxOf(out.width, out.height) * 0.75f
        val p = Paint()
        p.shader = RadialGradient(out.width / 2f, out.height / 2f, r,
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(170, 0, 0, 0)),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        Canvas(out).drawRect(0f, 0f, out.width.toFloat(), out.height.toFloat(), p)
        return out
    }

    private fun rotate(src: Bitmap) =
        Bitmap.createBitmap(src, 0, 0, src.width, src.height, Matrix().apply { postRotate(90f) }, true)

    private fun flip(src: Bitmap) =
        Bitmap.createBitmap(src, 0, 0, src.width, src.height, Matrix().apply { preScale(-1f, 1f) }, true)

    fun open() {
        preview.setImageBitmap(cur)
        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setPadding(a.dp(16), a.dp(8), a.dp(16), a.dp(16))
        }
        val bar = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
        bar.addView(Glass.iconButton(a, R.drawable.ic_back, light).apply { setOnClickListener { exit() } },
            LinearLayout.LayoutParams(a.dp(44), a.dp(44)))
        bar.addView(TextView(a).apply {
            text = "Фото"; textSize = 20f; setTextColor(fg); setTypeface(typeface, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = a.dp(12) })
        col.addView(bar, LinearLayout.LayoutParams(-1, -2))
        col.addView(preview, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = a.dp(12); bottomMargin = a.dp(12) })

        val chips = LinearLayout(a)
        fun chip(t: String, f: (Bitmap) -> Bitmap) {
            val b = Glass.button(a, t, light)
            b.textSize = 15f
            b.setOnClickListener { edit(f) }
            chips.addView(b, LinearLayout.LayoutParams(-2, a.dp(44)).apply { marginEnd = a.dp(8) })
        }
        chip("Ч/Б", filter(bw))
        chip("Сепия", filter(sepia))
        chip("Яркие цвета", filter(vivid))
        chip("Контраст", filter(contrast(1.3f)))
        chip("Светлее", filter(bright(35f)))
        chip("Темнее", filter(bright(-35f)))
        chip("Тёплый", filter(warm))
        chip("Холодный", filter(cool))
        chip("Негатив", filter(invert))
        chip("Размытие", { blur(it) })
        chip("Виньетка", { vignette(it) })
        chip("Повернуть", { rotate(it) })
        chip("Зеркало", { flip(it) })
        col.addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(chips) },
            LinearLayout.LayoutParams(-1, -2))

        val actions = LinearLayout(a)
        val reset = Glass.button(a, "Сбросить", light)
        reset.setOnClickListener { cur = original; preview.setImageBitmap(cur) }
        val save = Glass.button(a, "Сохранить в галерею", light)
        save.setOnClickListener {
            Toast.makeText(a, if (Pics.save(a, cur)) "Сохранено в галерею" else "Не удалось сохранить", Toast.LENGTH_SHORT).show()
        }
        actions.addView(reset, LinearLayout.LayoutParams(0, a.dp(52), 1f).apply { marginEnd = a.dp(8) })
        actions.addView(save, LinearLayout.LayoutParams(0, a.dp(52), 2f))
        col.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(12) })
        show(col)
    }
}
