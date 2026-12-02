package dev.pillboard.keyboard

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** The calculator panel's engine: + − × ÷ and %, with the usual precedence (200+10% is 220, 50% is 0.5). Returns null for anything it cannot evaluate. */
internal object Calc {
    private class P(val s: String) {
        var i = 0
        fun peek() = if (i < s.length) s[i] else '\u0000'
        fun expr(): Double {
            var v = term()
            while (true) when (peek()) {
                '+' -> { i++; v += operand(v) }
                '-', '−' -> { i++; v -= operand(v) }
                else -> return v
            }
        }
        /** After + or −, a bare "10%" means 10% of what is on the left (200+10% = 220); anywhere else % is just ÷100. */
        fun operand(left: Double): Double {
            val st = i; val t = term()
            return if (Regex("[0-9.]+%+").matches(s.substring(st, i))) left * t else t
        }
        fun term(): Double {
            var v = unary()
            while (true) when (peek()) {
                '*', '×' -> { i++; v *= unary() }
                '/', '÷' -> { i++; val d = unary(); if (d == 0.0) throw ArithmeticException(); v /= d }
                else -> return v
            }
        }
        fun unary(): Double = when (peek()) { '-', '−' -> { i++; -unary() }; '+' -> { i++; unary() }; else -> number() }
        fun number(): Double {
            val st = i
            while (peek().isDigit() || peek() == '.') i++
            if (st == i) throw IllegalArgumentException()
            var v = s.substring(st, i).toDouble()
            while (peek() == '%') { i++; v /= 100.0 }
            return v
        }
    }

    fun eval(expr: String): Double? = try {
        val p = P(expr.trim()); val v = p.expr()
        if (p.i != p.s.length || v.isNaN() || v.isInfinite()) null else v
    } catch (_: Exception) { null }

    /** 96.0 -> "96", 0.1+0.2 -> "0.3", at most 10 significant digits. */
    fun format(v: Double): String {
        val b = BigDecimal(v).round(MathContext(10, RoundingMode.HALF_UP)).stripTrailingZeros()
        val s = if (b.scale() < 0) b.setScale(0).toPlainString() else b.toPlainString()
        return if (s == "-0") "0" else s
    }
}
