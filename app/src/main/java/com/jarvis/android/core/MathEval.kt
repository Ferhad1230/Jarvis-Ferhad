package com.jarvis.android.core

import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.abs
import kotlin.math.pow

/**
 * Dəqiq riyazi ifadə hesablayıcısı (calculate aləti): modelin "kafadan" hesablama səhvlərinin qarşısını alır.
 * Dəstəklənir: + - * / ^ ! %(faiz) mötərizə, gizli vurma (2(3+4), 2pi),
 * sin cos tan (radian), sind cosd tand (dərəcə), asin acos atan, sqrt cbrt abs ln log(x) log(x,b) exp
 * floor ceil round(x) round(x,n) pow min max mod fact gcd lcm ncr npr, sabitlər pi e tau.
 */
object MathEval {
    class MathError(msg: String) : Exception(msg)

    /** Only accept a standalone expression. Natural-language problems go to the solver. */
    fun tryExpression(expression: String): String? {
        val src = expression.trim()
        if (src.isEmpty() || src.length > 160 ||
            !src.matches(Regex("[0-9a-zA-Z\\s+\\-*/^!%().,;×÷−–√π]+"))) return null
        // Bound nesting and factorial/combinatorics work on the UI device.
        if (src.count { it == '(' } > 20 || src.count { it == '!' } > 3 ||
            Regex("(?i)\\b(ncr|npr)\\s*\\(").containsMatchIn(src)) return null
        val value = try { eval(src) } catch (_: Exception) { return null }
        if (!value.isFinite()) return null
        return "$src = ${format(value)}"
    }

    fun run(expression: String): String {
        val src = expression.trim()
        if (src.isEmpty()) return "İfadə boşdur."
        return try {
            val v = eval(src)
            "$src = ${format(v)}"
        } catch (e: MathError) {
            "Hesablama xətası: ${e.message}"
        } catch (e: Exception) {
            "İfadə oxunmadı: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    fun eval(src: String): Double {
        val s = src.lowercase()
            .replace("×", "*").replace("÷", "/").replace("−", "-").replace("–", "-")
            .replace("√", "sqrt").replace("π", "pi").replace("**", "^")
            .replace(" ", "").replace("\u00A0", "")
        val p = Parser(s)
        val v = p.parseExpr()
        if (p.pos != s.length) throw MathError("gözlənilməz simvol '${s[p.pos]}'")
        return v
    }

    fun format(d: Double): String {
        if (d.isNaN()) return "təyin olunmamış (NaN)"
        if (d.isInfinite()) return if (d > 0) "∞" else "-∞"
        if (abs(d) < 1e15 && d == Math.rint(d)) return d.toLong().toString()
        val bd = BigDecimal(d).round(MathContext(12)).stripTrailingZeros()
        return if (abs(d) >= 1e15 || abs(d) < 1e-9) bd.toString() else bd.toPlainString()
    }

    private fun fact(v: Double): Double {
        if (v < 0 || v != Math.rint(v)) throw MathError("faktorial yalnız mənfi olmayan tam ədəd üçündür")
        if (v > 170) throw MathError("faktorial çox böyükdür")
        var r = 1.0
        for (i in 2..v.toInt()) r *= i
        return r
    }

    private fun gcd(a: Long, b: Long): Long = if (b == 0L) abs(a) else gcd(b, a % b)

    private fun toLong(v: Double, name: String): Long {
        if (v != Math.rint(v)) throw MathError("$name tam ədəd tələb edir")
        return v.toLong()
    }

    private class Parser(val s: String) {
        var pos = 0

        fun peek(): Char = if (pos < s.length) s[pos] else '\u0000'
        fun eat(c: Char): Boolean {
            if (peek() == c) { pos++; return true }
            return false
        }

        fun parseExpr(): Double {
            var v = parseTerm()
            while (true) {
                v = when {
                    eat('+') -> v + parseTerm()
                    eat('-') -> v - parseTerm()
                    else -> return v
                }
            }
        }

        fun parseTerm(): Double {
            var v = parseUnary()
            while (true) {
                if (eat('*')) {
                    v *= parseUnary()
                } else if (eat('/')) {
                    val d = parseUnary()
                    if (d == 0.0) throw MathError("sıfıra bölmə")
                    v /= d
                } else if (peek() == '(' || peek().isLetter()) {
                    v *= parseUnary()          // gizli vurma: 2(3+4), 2pi
                } else {
                    return v
                }
            }
        }

        fun parseUnary(): Double {
            if (eat('-')) return -parseUnary()
            if (eat('+')) return parseUnary()
            return parsePower()
        }

        fun parsePower(): Double {
            val base = parsePostfix()
            if (eat('^')) return base.pow(parseUnary())      // sağdan sola: 2^3^2 = 2^9
            return base
        }

        fun parsePostfix(): Double {
            var v = parsePrimary()
            while (true) {
                if (eat('!')) v = fact(v)
                else if (eat('%')) v /= 100.0
                else return v
            }
        }

        fun parsePrimary(): Double {
            if (eat('(')) {
                val v = parseExpr()
                if (!eat(')')) throw MathError("mötərizə bağlanmayıb")
                return v
            }
            val c = peek()
            if (c.isDigit() || c == '.') return parseNumber()
            if (c.isLetter()) return parseName()
            throw MathError(if (pos >= s.length) "ifadə yarımçıqdır" else "gözlənilməz simvol '$c'")
        }

        fun parseNumber(): Double {
            val st = pos
            while (peek().isDigit() || peek() == '.') pos++
            if (peek() == 'e') {
                val n1 = if (pos + 1 < s.length) s[pos + 1] else '\u0000'
                val n2 = if (pos + 2 < s.length) s[pos + 2] else '\u0000'
                if (n1.isDigit() || ((n1 == '+' || n1 == '-') && n2.isDigit())) {
                    pos += 2
                    while (peek().isDigit()) pos++
                }
            }
            return s.substring(st, pos).toDoubleOrNull() ?: throw MathError("yanlış ədəd '${s.substring(st, pos)}'")
        }

        fun parseName(): Double {
            val st = pos
            while (peek().isLetter()) pos++
            val name = s.substring(st, pos)
            if (!eat('(')) {
                return when (name) {
                    "pi" -> Math.PI
                    "e" -> Math.E
                    "tau" -> 2 * Math.PI
                    else -> throw MathError("naməlum ad '$name'")
                }
            }
            val args = ArrayList<Double>()
            if (!eat(')')) {
                while (true) {
                    args.add(parseExpr())
                    if (eat(',') || eat(';')) continue
                    if (eat(')')) break
                    throw MathError("mötərizə bağlanmayıb")
                }
            }
            return call(name, args)
        }

        private fun need(name: String, args: List<Double>, n: Int) {
            if (args.size != n) throw MathError("$name($n arqument) tələb edir")
        }

        fun call(name: String, a: List<Double>): Double = when (name) {
            "sin" -> { need(name, a, 1); Math.sin(a[0]) }
            "cos" -> { need(name, a, 1); Math.cos(a[0]) }
            "tan" -> { need(name, a, 1); Math.tan(a[0]) }
            "sind" -> { need(name, a, 1); Math.sin(Math.toRadians(a[0])) }
            "cosd" -> { need(name, a, 1); Math.cos(Math.toRadians(a[0])) }
            "tand" -> { need(name, a, 1); Math.tan(Math.toRadians(a[0])) }
            "asin" -> { need(name, a, 1); Math.asin(a[0]) }
            "acos" -> { need(name, a, 1); Math.acos(a[0]) }
            "atan" -> { need(name, a, 1); Math.atan(a[0]) }
            "sqrt" -> { need(name, a, 1); if (a[0] < 0) throw MathError("mənfi ədədin həqiqi kökü yoxdur"); Math.sqrt(a[0]) }
            "cbrt" -> { need(name, a, 1); Math.cbrt(a[0]) }
            "abs" -> { need(name, a, 1); abs(a[0]) }
            "ln" -> { need(name, a, 1); if (a[0] <= 0) throw MathError("ln yalnız müsbət ədəd üçündür"); Math.log(a[0]) }
            "log" -> {
                if (a.size == 1) { if (a[0] <= 0) throw MathError("log yalnız müsbət ədəd üçündür"); Math.log10(a[0]) }
                else { need(name, a, 2); Math.log(a[0]) / Math.log(a[1]) }
            }
            "exp" -> { need(name, a, 1); Math.exp(a[0]) }
            "floor" -> { need(name, a, 1); Math.floor(a[0]) }
            "ceil" -> { need(name, a, 1); Math.ceil(a[0]) }
            "round" -> {
                if (a.size == 1) Math.floor(a[0] + 0.5)
                else { need(name, a, 2); val m = 10.0.pow(a[1]); Math.rint(a[0] * m) / m }
            }
            "pow" -> { need(name, a, 2); a[0].pow(a[1]) }
            "min" -> { if (a.isEmpty()) throw MathError("min arqument tələb edir"); a.minOrNull()!! }
            "max" -> { if (a.isEmpty()) throw MathError("max arqument tələb edir"); a.maxOrNull()!! }
            "mod" -> { need(name, a, 2); if (a[1] == 0.0) throw MathError("sıfıra bölmə"); a[0] - a[1] * Math.floor(a[0] / a[1]) }
            "fact" -> { need(name, a, 1); fact(a[0]) }
            "gcd" -> { need(name, a, 2); gcd(toLong(a[0], name), toLong(a[1], name)).toDouble() }
            "lcm" -> {
                need(name, a, 2)
                val x = toLong(a[0], name); val y = toLong(a[1], name)
                if (x == 0L || y == 0L) 0.0 else abs(x / gcd(x, y) * y).toDouble()
            }
            "ncr" -> { need(name, a, 2); comb(a[0], a[1], false) }
            "npr" -> { need(name, a, 2); comb(a[0], a[1], true) }
            else -> throw MathError("naməlum funksiya '$name'")
        }

        private fun comb(nD: Double, kD: Double, perm: Boolean): Double {
            val n = toLong(nD, "n"); val k = toLong(kD, "k")
            if (n < 0 || k < 0 || k > n) throw MathError("n ≥ k ≥ 0 olmalıdır")
            var r = 1.0
            for (i in 1..k) r = if (perm) r * (n - k + i) else r * (n - k + i) / i
            return r
        }
    }
}
