package com.example.agent

import android.app.TimePickerDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray

private const val MATCH = -1
private const val WRAP = -2

/** Раздел «Инструменты»: калькулятор, заметки, таймер, будильник, фонарик, громкость, состояние телефона, ключ ИИ. */
class Tools(
    private val a: AppCompatActivity,
    private val light: Boolean,
    private val show: (View) -> Unit,
    private val exit: () -> Unit
) {
    private val fg = Glass.fg(light)

    private class Item(val icon: Int, val title: String, val go: () -> Unit)

    private fun lbl(t: String, sp: Float = 16f, bold: Boolean = false) = TextView(a).apply {
        text = t; textSize = sp; setTextColor(fg)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun lp(w: Int, h: Int, wt: Float = 0f) = LinearLayout.LayoutParams(w, h, wt)

    private fun toast(t: String) = Toast.makeText(a, t, Toast.LENGTH_SHORT).show()

    private fun page(title: String, back: () -> Unit, body: View): View {
        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setPadding(a.dp(16), a.dp(8), a.dp(16), a.dp(16))
        }
        val bar = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
        bar.addView(Glass.iconButton(a, R.drawable.ic_back, light).apply { setOnClickListener { back() } },
            lp(a.dp(44), a.dp(44)))
        bar.addView(lbl(title, 20f, true), lp(0, WRAP, 1f).apply { marginStart = a.dp(12) })
        col.addView(bar, lp(MATCH, WRAP))
        col.addView(body, lp(MATCH, 0, 1f).apply { topMargin = a.dp(12) })
        return col
    }

    private fun tile(icon: Int, text: String, onClick: () -> Unit): View = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        setPadding(a.dp(8), a.dp(16), a.dp(8), a.dp(16))
        addView(ImageView(a).apply { setImageResource(icon); setColorFilter(fg) }, lp(a.dp(36), a.dp(36)))
        addView(lbl(text, 15f).apply { gravity = Gravity.CENTER }, lp(WRAP, WRAP).apply { topMargin = a.dp(8) })
        Glass.style(this, light, 24, true)
        isClickable = true
        setOnClickListener { onClick() }
        Glass.press(this)
    }

    fun home() {
        val items = listOf(
            Item(R.drawable.ic_calc, "Калькулятор") { calculator() },
            Item(R.drawable.ic_note, "Заметки") { notes() },
            Item(R.drawable.ic_timer, "Таймер") { timer() },
            Item(R.drawable.ic_alarm, "Будильник") {
                TimePickerDialog(a, { _, h, m -> toast(Actions.alarm(a, h, m, "GhostEyes")) }, 7, 0, true).show()
            },
            Item(R.drawable.ic_torch, "Фонарик") { toast(Actions.torchToggle(a)) },
            Item(R.drawable.ic_volume, "Громкость") { volume() },
            Item(R.drawable.ic_info, "Состояние") { info() },
            Item(R.drawable.ic_key, "Ключ ИИ") { keyPage() }
        )
        val grid = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        items.chunked(2).forEach { pair ->
            val row = LinearLayout(a)
            pair.forEach { item ->
                row.addView(tile(item.icon, item.title, item.go),
                    lp(0, a.dp(112), 1f).apply { setMargins(a.dp(6), a.dp(6), a.dp(6), a.dp(6)) })
            }
            if (pair.size == 1) row.addView(View(a), lp(0, a.dp(112), 1f))
            grid.addView(row, lp(MATCH, WRAP))
        }
        show(page("Инструменты", exit, ScrollView(a).apply { addView(grid) }))
    }

    private fun calculator() {
        var expr = ""
        val shownTv = lbl("0", 36f, true).apply { gravity = Gravity.END }
        val result = lbl("", 22f).apply { gravity = Gravity.END; alpha = 0.65f }
        fun refresh() {
            shownTv.text = if (expr.isEmpty()) "0" else expr
            result.text = if (expr.isEmpty()) "" else try { Calc.fmt(Calc.eval(expr)) } catch (e: Exception) { "" }
        }
        val keys = listOf(
            listOf("C", "(", ")", "÷"), listOf("7", "8", "9", "×"), listOf("4", "5", "6", "−"),
            listOf("1", "2", "3", "+"), listOf("0", ".", "⌫", "=")
        )
        val pad = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        keys.forEach { r ->
            val row = LinearLayout(a)
            r.forEach { k ->
                val b = Glass.button(a, k, light, round = true)
                b.textSize = 24f
                b.setOnClickListener {
                    when (k) {
                        "C" -> expr = ""
                        "⌫" -> expr = expr.dropLast(1)
                        "=" -> {
                            val v = try { Calc.fmt(Calc.eval(expr)) } catch (e: Exception) { "ошибка" }
                            if (v != "ошибка") expr = v
                        }
                        else -> expr += k
                    }
                    refresh()
                }
                row.addView(b, lp(0, a.dp(64), 1f).apply { setMargins(a.dp(4), a.dp(4), a.dp(4), a.dp(4)) })
            }
            pad.addView(row, lp(MATCH, WRAP))
        }
        val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        body.addView(View(a), lp(MATCH, 0, 1f))
        body.addView(shownTv, lp(MATCH, WRAP))
        body.addView(result, lp(MATCH, WRAP).apply { bottomMargin = a.dp(12) })
        body.addView(pad, lp(MATCH, WRAP))
        show(page("Калькулятор", { home() }, body))
    }

    private fun notes() {
        val prefs = a.getSharedPreferences("ghosteyes", Context.MODE_PRIVATE)
        fun load(): MutableList<String> {
            val arr = JSONArray(prefs.getString("notes", "[]"))
            return MutableList(arr.length()) { arr.getString(it) }
        }
        fun save(l: List<String>) { prefs.edit().putString("notes", JSONArray(l).toString()).apply() }
        val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        fun render() {
            list.removeAllViews()
            val l = load()
            if (l.isEmpty()) list.addView(lbl("Пока пусто", 15f).apply { alpha = 0.6f })
            l.forEachIndexed { i, t ->
                val row = LinearLayout(a).apply {
                    gravity = Gravity.CENTER_VERTICAL; setPadding(a.dp(14), a.dp(8), a.dp(6), a.dp(8))
                }
                Glass.style(row, light, 20, false)
                row.addView(lbl(t, 16f), lp(0, WRAP, 1f))
                row.addView(Glass.iconButton(a, R.drawable.ic_close, light).apply {
                    setOnClickListener { val x = load(); x.removeAt(i); save(x); render() }
                }, lp(a.dp(40), a.dp(40)))
                list.addView(row, lp(MATCH, WRAP).apply { topMargin = a.dp(8) })
            }
        }
        render()
        val input = EditText(a).apply {
            hint = "Новая заметка"; setHintTextColor(Color.argb(130, if (light) 0 else 255, if (light) 0 else 255, if (light) 0 else 255))
            setTextColor(fg); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setPadding(a.dp(16), a.dp(10), a.dp(16), a.dp(10))
        }
        Glass.style(input, light, 22, false)
        val add = Glass.button(a, "Сохранить", light)
        add.setOnClickListener {
            val t = input.text.toString().trim()
            if (t.isNotEmpty()) { val x = load(); x.add(0, t); save(x); input.setText(""); render() }
        }
        val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        body.addView(input, lp(MATCH, WRAP))
        body.addView(add, lp(MATCH, a.dp(48)).apply { topMargin = a.dp(8) })
        body.addView(ScrollView(a).apply { addView(list) }, lp(MATCH, 0, 1f).apply { topMargin = a.dp(8) })
        show(page("Заметки", { home() }, body))
    }

    private fun timer() {
        val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        listOf(1, 5, 10, 15, 30, 60).forEach { m ->
            val b = Glass.button(a, "$m мин", light)
            b.setOnClickListener { toast(Actions.timer(a, m * 60)) }
            body.addView(b, lp(MATCH, a.dp(52)).apply { topMargin = a.dp(8) })
        }
        show(page("Таймер", { home() }, ScrollView(a).apply { addView(body) }))
    }

    private fun volume() {
        val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        listOf("Громче" to "up", "Тише" to "down", "Выключить звук" to "mute").forEach { (t, d) ->
            val b = Glass.button(a, t, light)
            b.setOnClickListener { Actions.volume(a, d) }
            body.addView(b, lp(MATCH, a.dp(56)).apply { topMargin = a.dp(8) })
        }
        show(page("Громкость", { home() }, body))
    }

    /** Личный ключ Gemini: у каждого человека свой лимит ИИ, независимо от других */
    private fun keyPage() {
        val prefs = a.getSharedPreferences("ghosteyes", Context.MODE_PRIVATE)
        val dim = Color.argb(130, if (light) 0 else 255, if (light) 0 else 255, if (light) 0 else 255)
        val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val state = lbl("", 15f).apply { alpha = 0.8f }
        fun refresh() {
            state.text = if (prefs.getString("gemkey", "").isNullOrBlank()) "Сейчас: общий ключ (если админ разрешил)" else "Сейчас: твой личный ключ"
        }
        refresh()
        body.addView(lbl("У каждого человека свой лимит ИИ. Получи бесплатный ключ на aistudio.google.com (кнопка Get API key) и вставь сюда.", 15f))
        body.addView(state, lp(MATCH, WRAP).apply { topMargin = a.dp(8) })
        val input = EditText(a).apply {
            hint = "Ключ ИИ"; setHintTextColor(dim); setTextColor(fg)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(a.dp(16), a.dp(12), a.dp(16), a.dp(12))
            setText(prefs.getString("gemkey", ""))
        }
        Glass.style(input, light, 22, false)
        body.addView(input, lp(MATCH, WRAP).apply { topMargin = a.dp(12) })
        val save = Glass.button(a, "Сохранить", light)
        save.setOnClickListener {
            prefs.edit().putString("gemkey", input.text.toString().trim()).apply()
            refresh(); toast("Сохранено")
        }
        body.addView(save, lp(MATCH, a.dp(52)).apply { topMargin = a.dp(12) })
        val clear = Glass.button(a, "Удалить ключ", light)
        clear.setOnClickListener {
            prefs.edit().remove("gemkey").apply(); input.setText(""); refresh(); toast("Удалено")
        }
        body.addView(clear, lp(MATCH, a.dp(52)).apply { topMargin = a.dp(8) })
        show(page("Ключ ИИ", { home() }, ScrollView(a).apply { addView(body) }))
    }

    private fun info() {
        val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        body.addView(lbl(Actions.info(a), 18f))
        show(page("Состояние", { home() }, body))
    }
}
