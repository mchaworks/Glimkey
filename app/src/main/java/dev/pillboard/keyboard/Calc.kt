package dev.pillboard.keyboard

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * The calculator panel's engine: + − × ÷ ^ % !, brackets, sin cos tan (and their inverses), ln, log, √, π and e, with the usual
 * precedence (−2^2 is −4, 200+10% is 220, 50% is 0.5). Multiplication can be left out (2π, 3(4), 2sin(30)). Missing closing
 * brackets are closed for you. Returns null for anything it cannot evaluate.
 */
internal object Calc {
    /** Function tokens the panel puts into the expression (longest first, so sin⁻¹ wins over sin). */
    val FUNCS = listOf("sin⁻¹", "cos⁻¹", "tan⁻¹", "sin", "cos", "tan", "ln", "log")

    private val PCT = Regex("[0-9.]+%+")

    private class P(val s: String, val deg: Boolean) {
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
            return if (PCT.matches(s.substring(st, i))) left * t else t
        }
        fun term(): Double {
            var v = unary()
            while (true) {
                when (peek()) {
                    '*', '×' -> { i++; v *= unary() }
                    '/', '÷' -> { i++; val d = unary(); if (d == 0.0) throw ArithmeticException(); v /= d }
                    else -> if (startsPrimary()) v *= unary() else return v      // 2π, 3(4), 2sin(30)
                }
            }
        }
        fun startsPrimary(): Boolean {
            val c = peek()
            return c.isDigit() || c == '.' || c == '(' || c == 'π' || c == 'e' || c == '√' || FUNCS.any { s.startsWith(it, i) }
        }
        fun unary(): Double = when (peek()) { '-', '−' -> { i++; -unary() }; '+' -> { i++; unary() }; else -> power() }
        /** x^y binds tighter than a minus in front of it: −2^2 = −4, and 2^−3 works. */
        fun power(): Double {
            val b = postfix()
            if (peek() != '^') return b
            i++
            return b.pow(unary())
        }
        fun postfix(): Double {
            var v = primary()
            while (true) when (peek()) {
                '!' -> { i++; v = fact(v) }
                '%' -> { i++; v /= 100.0 }
                else -> return v
            }
        }
        fun close() { if (peek() == ')') i++ else if (i < s.length) throw IllegalArgumentException() }   // a missing ) at the very end is closed for you
        fun primary(): Double {
            val c = peek()
            if (c.isDigit() || c == '.') return number()
            if (c == '(') { i++; val v = expr(); close(); return v }
            if (c == 'π') { i++; return PI }
            if (c == 'e') { i++; return Math.E }
            if (c == '√') { i++; val v = unary(); if (v < 0) throw ArithmeticException(); return sqrt(v) }
            val f = FUNCS.firstOrNull { s.startsWith(it, i) } ?: throw IllegalArgumentException()
            i += f.length
            if (peek() != '(') throw IllegalArgumentException()
            i++
            val v = expr(); close()
            return apply(f, v)
        }
        fun number(): Double {
            val st = i
            while (peek().isDigit() || peek() == '.') i++
            if (st == i) throw IllegalArgumentException()
            // 1.5E-7: the way a very big or small result is written
            if (peek() == 'E') {
                val save = i; i++
                if (peek() == '-' || peek() == '−' || peek() == '+') i++
                val ds = i
                while (peek().isDigit()) i++
                if (ds == i) i = save
            }
            return s.substring(st, i).replace('−', '-').toDouble()
        }

        fun apply(f: String, v: Double): Double = when (f) {
            "sin" -> if (deg) sinDeg(v) else sin(v)
            "cos" -> if (deg) cosDeg(v) else cos(v)
            "tan" -> if (deg) tanDeg(v) else tan(v)
            "sin⁻¹" -> { if (v < -1 || v > 1) throw ArithmeticException(); asin(v).let { if (deg) Math.toDegrees(it) else it } }
            "cos⁻¹" -> { if (v < -1 || v > 1) throw ArithmeticException(); acos(v).let { if (deg) Math.toDegrees(it) else it } }
            "tan⁻¹" -> atan(v).let { if (deg) Math.toDegrees(it) else it }
            "ln" -> { if (v <= 0) throw ArithmeticException(); ln(v) }
            "log" -> { if (v <= 0) throw ArithmeticException(); log10(v) }
            else -> throw IllegalArgumentException()
        }
    }

    /** Whole multiples of 90° are exact (sin 180 is 0, not 1.2E-16); everything else goes through radians. */
    private fun deg360(v: Double): Double { val r = v % 360.0; return if (r < 0) r + 360.0 else r }
    private fun sinDeg(v: Double): Double = when (deg360(v)) { 0.0, 180.0 -> 0.0; 90.0 -> 1.0; 270.0 -> -1.0; else -> sin(Math.toRadians(v)) }
    private fun cosDeg(v: Double): Double = when (deg360(v)) { 90.0, 270.0 -> 0.0; 0.0 -> 1.0; 180.0 -> -1.0; else -> cos(Math.toRadians(v)) }
    private fun tanDeg(v: Double): Double = when (deg360(v)) { 0.0, 180.0 -> 0.0; 90.0, 270.0 -> throw ArithmeticException(); else -> tan(Math.toRadians(v)) }

    private fun fact(v: Double): Double {
        if (v < 0 || v != floor(v) || v > 170) throw ArithmeticException()
        var r = 1.0
        for (k in 2..v.toInt()) r *= k
        return r
    }

    private val OPS = charArrayOf('+', '−', '-', '×', '÷', '*', '/', '^')

    /** [deg] true = angles in degrees, false = radians. A trailing operator (5+) is ignored. */
    fun eval(expr: String, deg: Boolean = true): Double? = try {
        val p = P(expr.trim().trimEnd(*OPS), deg); val v = p.expr()
        if (p.i != p.s.length || v.isNaN() || v.isInfinite()) null else v
    } catch (_: Exception) { null }

    /** 96.0 -> "96", 0.1+0.2 -> "0.3", at most 10 significant digits; very big or small numbers as 1.2345E15 or 4.5E-12. */
    fun format(v: Double): String {
        if (v == 0.0) return "0"
        val b = BigDecimal(v).round(MathContext(10, RoundingMode.HALF_UP)).stripTrailingZeros()
        val a = abs(v)
        if (a >= 1e12 || a < 1e-9) {
            val exp = b.precision() - b.scale() - 1
            val mant = b.movePointLeft(exp).stripTrailingZeros().toPlainString()
            return "${mant}E${if (exp < 0) "-" else ""}${abs(exp)}"
        }
        val s = if (b.scale() < 0) b.setScale(0).toPlainString() else b.toPlainString()
        return if (s == "-0") "0" else s
    }
}
