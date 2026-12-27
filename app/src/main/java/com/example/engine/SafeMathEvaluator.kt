package com.example.engine

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Pure Kotlin recursive-descent math evaluator for the local `calculator` tool.
 * Supports arithmetic (+, -, *, /, %, ^), parentheses, constants (pi, e),
 * and common functions (sqrt, abs, sin, cos, tan, log, ln, round, floor, ceil, min, max, pow).
 */
object SafeMathEvaluator {
  fun evaluate(expression: String): Double {
    val parser = Parser(expression)
    val result = parser.parseExpression()
    parser.skipWhitespace()
    if (parser.pos < parser.input.length) {
      throw IllegalArgumentException("Unexpected character '${parser.input[parser.pos]}' at position ${parser.pos}")
    }
    return result
  }

  private class Parser(val input: String) {
    var pos = 0

    fun skipWhitespace() {
      while (pos < input.length && input[pos].isWhitespace()) pos++
    }

    private fun eat(ch: Char): Boolean {
      skipWhitespace()
      if (pos < input.length && input[pos] == ch) {
        pos++
        return true
      }
      return false
    }

    fun parseExpression(): Double {
      var x = parseTerm()
      while (true) {
        when {
          eat('+') -> x += parseTerm()
          eat('-') -> x -= parseTerm()
          else -> return x
        }
      }
    }

    private fun parseTerm(): Double {
      var x = parseFactor()
      while (true) {
        when {
          eat('*') -> x *= parseFactor()
          eat('/') -> {
            val divisor = parseFactor()
            if (divisor == 0.0) throw ArithmeticException("Division by zero")
            x /= divisor
          }
          eat('%') -> x %= parseFactor()
          else -> return x
        }
      }
    }

    private fun parseFactor(): Double {
      if (eat('+')) return parseFactor()
      if (eat('-')) return -parseFactor()

      var x: Double
      val startPos = pos
      skipWhitespace()
      if (eat('(')) {
        x = parseExpression()
        if (!eat(')')) throw IllegalArgumentException("Missing closing parenthesis ')'")
      } else if (pos < input.length && (input[pos].isDigit() || input[pos] == '.')) {
        while (pos < input.length && (input[pos].isDigit() || input[pos] == '.' || input[pos] == '_')) pos++
        val token = input.substring(startPos, pos).trim().replace("_", "")
        x = token.toDoubleOrNull() ?: throw IllegalArgumentException("Invalid number '$token'")
      } else if (pos < input.length && input[pos].isLetter()) {
        val nameStart = pos
        while (pos < input.length && (input[pos].isLetterOrDigit() || input[pos] == '_')) pos++
        val ident = input.substring(nameStart, pos).lowercase()
        x = when (ident) {
          "pi" -> Math.PI
          "e" -> Math.E
          else -> {
            if (!eat('(')) throw IllegalArgumentException("Unknown identifier '$ident'")
            val args = mutableListOf<Double>()
            if (!eat(')')) {
              args.add(parseExpression())
              while (eat(',')) {
                args.add(parseExpression())
              }
              if (!eat(')')) throw IllegalArgumentException("Missing ')' after arguments to $ident")
            }
            applyFunction(ident, args)
          }
        }
      } else {
        throw IllegalArgumentException("Unexpected end or character in expression: '$input'")
      }

      if (eat('^')) {
        x = x.pow(parseFactor())
      }
      return x
    }

    private fun applyFunction(name: String, args: List<Double>): Double {
      fun need(count: Int) {
        if (args.size != count) throw IllegalArgumentException("$name() expects $count argument(s), got ${args.size}")
      }
      return when (name) {
        "sqrt" -> { need(1); sqrt(args[0]) }
        "abs" -> { need(1); abs(args[0]) }
        "sin" -> { need(1); sin(args[0]) }
        "cos" -> { need(1); cos(args[0]) }
        "tan" -> { need(1); tan(args[0]) }
        "log", "log10" -> { need(1); log10(args[0]) }
        "ln" -> { need(1); ln(args[0]) }
        "round" -> { need(1); round(args[0]) }
        "floor" -> { need(1); floor(args[0]) }
        "ceil" -> { need(1); ceil(args[0]) }
        "min" -> args.minOrNull() ?: throw IllegalArgumentException("min() requires at least 1 argument")
        "max" -> args.maxOrNull() ?: throw IllegalArgumentException("max() requires at least 1 argument")
        "pow" -> { need(2); args[0].pow(args[1]) }
        else -> throw IllegalArgumentException("Unknown function '$name'")
      }
    }
  }
}
