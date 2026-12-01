package com.example.agent

import kotlin.math.*

/** Настоящий калькулятор: + − × ÷ ^ % скобки, sqrt sin cos tan ln log abs, pi e */
object Calc {
    fun eval(src: String): Double =
        Parser(src.lowercase().replace("×", "*").replace("÷", "/").replace("−", "-")
            .replace(",", ".").replace(" ", "")).parse()

    fun fmt(v: Double): String =
        if (v.isNaN() || v.isInfinite()) "ошибка"
        else if (v == floor(v) && abs(v) < 1e15) v.toLong().toString()
        else "%.10f".format(v).trimEnd('0').trimEnd('.')

    fun formatExpr(s: String): String = try { fmt(eval(s)) } catch (e: Exception) { "ошибка" }

    private class Parser(private val s: String) {
        private var i = 0

        fun parse(): Double {
            val v = expr()
            if (i != s.length) error("bad")
            return v
        }

        private fun peek(): Char = if (i < s.length) s[i] else '\u0000'

        private fun expr(): Double {
            var v = term()
            while (true) {
                when (peek()) {
                    '+' -> { i++; v += term() }
                    '-' -> { i++; v -= term() }
                    else -> return v
                }
            }
        }

        private fun term(): Double {
            var v = power()
            while (true) {
                when (peek()) {
                    '*' -> { i++; v *= power() }
                    '/' -> { i++; v /= power() }
                    else -> return v
                }
            }
        }

        private fun power(): Double {
            val b = unary()
            if (peek() == '^') { i++; return b.pow(power()) }
            return b
        }

        private fun unary(): Double {
            if (peek() == '-') { i++; return -unary() }
            if (peek() == '+') { i++; return unary() }
            var v = atom()
            while (peek() == '%') { i++; v /= 100.0 }
            return v
        }

        private fun atom(): Double {
            if (peek() == '(') {
                i++
                val v = expr()
                if (peek() != ')') error("no )")
                i++
                return v
            }
            if (peek().isDigit() || peek() == '.') {
                val st = i
                while (peek().isDigit() || peek() == '.') i++
                return s.substring(st, i).toDouble()
            }
            val st = i
            while (peek().isLetter()) i++
            val name = s.substring(st, i)
            if (name.isEmpty()) error("bad")
            if (name == "pi") return PI
            if (name == "e") return E
            if (peek() != '(') error("bad")
            i++
            val a = expr()
            if (peek() != ')') error("no )")
            i++
            return when (name) {
                "sqrt" -> sqrt(a)
                "sin" -> sin(a)
                "cos" -> cos(a)
                "tan" -> tan(a)
                "ln" -> ln(a)
                "log" -> log10(a)
                "abs" -> abs(a)
                else -> error("unknown")
            }
        }
    }
}
