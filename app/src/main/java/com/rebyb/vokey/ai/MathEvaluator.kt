package com.rebyb.vokey.ai

import java.util.Locale
import kotlin.math.PI
import kotlin.math.E
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Pure Kotlin arithmetic & scientific expression evaluator (JVM test-safe).
 */
object MathEvaluator {

    private val PERCENT_OF_REGEX = Regex(
        """(\d+(?:\.\d+)?)\s*%\s*of\s*(-?\d+(?:\.\d+)?)""",
        RegexOption.IGNORE_CASE
    )
    private val TRAILING_PERCENT_REGEX = Regex("""(\d+(?:\.\d+)?)%(?!\s*\d)""")

    fun evaluate(rawExpression: String): Result<Double> {
        val normalized = normalizeExpression(rawExpression)
        if (normalized.isBlank()) {
            return Result.failure(IllegalArgumentException("Expression khali hai."))
        }
        return runCatching {
            val parser = Parser(normalized)
            val result = parser.parseExpression()
            parser.expectEnd()
            if (result.isNaN() || result.isInfinite()) {
                throw ArithmeticException("Undefined result (division by zero ya overflow)")
            }
            result
        }
    }

    fun formatResult(value: Double): String {
        if (value.isNaN() || value.isInfinite()) return value.toString()
        val longVal = value.toLong()
        return if (abs(value - longVal.toDouble()) < 1e-10) {
            longVal.toString()
        } else {
            String.format(Locale.US, "%.8f", value)
                .trimEnd('0')
                .trimEnd('.')
        }
    }

    private fun normalizeExpression(raw: String): String {
        var s = raw.trim()
            .replace(",", "")
            .replace("×", "*")
            .replace("÷", "/")
            .replace("−", "-")
            .replace("π", "pi")
        s = PERCENT_OF_REGEX.replace(s) { m ->
            "((${m.groupValues[1]}/100.0)*${m.groupValues[2]})"
        }
        s = TRAILING_PERCENT_REGEX.replace(s) { m ->
            "(${m.groupValues[1]}/100.0)"
        }
        return s
    }

    private class Parser(private val expr: String) {
        private var pos = 0

        fun parseExpression(): Double = parseAddSub()

        fun expectEnd() {
            skipSpaces()
            if (pos < expr.length) {
                throw IllegalArgumentException("Unexpected character '${expr[pos]}' at position $pos")
            }
        }

        private fun parseAddSub(): Double {
            var x = parseMulDiv()
            while (true) {
                skipSpaces()
                when {
                    eat('+') -> x += parseMulDiv()
                    eat('-') -> x -= parseMulDiv()
                    else -> return x
                }
            }
        }

        private fun parseMulDiv(): Double {
            var x = parsePower()
            while (true) {
                skipSpaces()
                when {
                    eat('*') -> x *= parsePower()
                    eat('/') -> {
                        val denom = parsePower()
                        if (denom == 0.0) throw ArithmeticException("Division by zero allowed nahi hai")
                        x /= denom
                    }
                    eat('%') -> {
                        val denom = parsePower()
                        if (denom == 0.0) throw ArithmeticException("Modulo by zero allowed nahi hai")
                        x %= denom
                    }
                    else -> return x
                }
            }
        }

        private fun parsePower(): Double {
            val base = parseUnary()
            skipSpaces()
            return if (eat('^')) {
                base.pow(parsePower())
            } else {
                base
            }
        }

        private fun parseUnary(): Double {
            skipSpaces()
            return when {
                eat('+') -> parseUnary()
                eat('-') -> -parseUnary()
                else -> parsePrimary()
            }
        }

        private fun parsePrimary(): Double {
            skipSpaces()
            if (pos >= expr.length) throw IllegalArgumentException("Unexpected end of expression")

            if (eat('(')) {
                val inner = parseExpression()
                if (!eat(')')) throw IllegalArgumentException("Missing closing ')'")
                return inner
            }

            val start = pos
            val ch = expr[pos]
            if (ch in '0'..'9' || ch == '.') {
                while (pos < expr.length && (expr[pos] in '0'..'9' || expr[pos] == '.')) {
                    pos++
                }
                return expr.substring(start, pos).toDoubleOrNull()
                    ?: throw IllegalArgumentException("Invalid number")
            }

            if (ch.isLetter()) {
                while (pos < expr.length && (expr[pos].isLetterOrDigit() || expr[pos] == '_')) {
                    pos++
                }
                val ident = expr.substring(start, pos).lowercase(Locale.ROOT)
                skipSpaces()
                if (eat('(')) {
                    val arg = parseExpression()
                    if (!eat(')')) throw IllegalArgumentException("Missing ')' after $ident")
                    return applyFunction(ident, arg)
                }
                return when (ident) {
                    "pi" -> PI
                    "e" -> E
                    else -> throw IllegalArgumentException("Unknown identifier '$ident'")
                }
            }

            throw IllegalArgumentException("Unexpected character '$ch' at position $pos")
        }

        private fun applyFunction(name: String, arg: Double): Double {
            return when (name) {
                "sqrt" -> {
                    if (arg < 0.0) throw ArithmeticException("Negative number ka sqrt nahi nikal sakte")
                    sqrt(arg)
                }
                "abs" -> abs(arg)
                "sin" -> sin(Math.toRadians(arg))
                "cos" -> cos(Math.toRadians(arg))
                "tan" -> tan(Math.toRadians(arg))
                "log", "log10" -> log10(arg)
                "ln" -> ln(arg)
                "round" -> round(arg)
                "ceil" -> ceil(arg)
                "floor" -> floor(arg)
                else -> throw IllegalArgumentException("Unknown function '$name'")
            }
        }

        private fun skipSpaces() {
            while (pos < expr.length && expr[pos].isWhitespace()) pos++
        }

        private fun eat(target: Char): Boolean {
            skipSpaces()
            if (pos < expr.length && expr[pos] == target) {
                pos++
                return true
            }
            return false
        }
    }
}
