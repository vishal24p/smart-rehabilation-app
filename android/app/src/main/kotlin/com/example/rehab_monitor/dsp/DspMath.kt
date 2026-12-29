package com.example.rehab_monitor.dsp

import java.math.BigDecimal
import kotlin.math.*

object DspMath {

    fun wrap(angle: Double): Double {
        val shifted = angle + 180.0
        val rem = shifted % 360.0
        val positiveMod = if (rem < 0.0) rem + 360.0 else rem
        return positiveMod - 180.0
    }

    fun gravityTilt(accel: List<Double>, axisIndex: Int, axisSign: Int): Double {
        val u = (axisIndex + 1) % 3
        val v = (axisIndex + 2) % 3
        return -Math.toDegrees(atan2(axisSign * accel[v], accel[u]))
    }

    fun mean(values: Collection<Double>): Double {
        if (values.isEmpty()) return 0.0
        var sum = 0.0
        for (v in values) sum += v
        return sum / values.size
    }

    fun meanInt(values: Collection<Int>): Double {
        if (values.isEmpty()) return 0.0
        var sum = 0.0
        for (v in values) sum += v.toDouble()
        return sum / values.size
    }

    fun median(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        val n = sorted.size
        return if (n % 2 == 1) {
            sorted[n / 2]
        } else {
            (sorted[n / 2 - 1] + sorted[n / 2]) / 2.0
        }
    }

    fun medianInt(values: List<Int>): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        val n = sorted.size
        return if (n % 2 == 1) {
            sorted[n / 2].toDouble()
        } else {
            (sorted[n / 2 - 1] + sorted[n / 2]) / 2.0
        }
    }

    fun mad(values: List<Double>, center: Double = median(values)): Double {
        if (values.isEmpty()) return 0.0
        val deviations = values.map { abs(it - center) }
        return median(deviations)
    }

    fun madInt(values: List<Int>, center: Double = medianInt(values)): Double {
        if (values.isEmpty()) return 0.0
        val deviations = values.map { abs(it.toDouble() - center) }
        return median(deviations)
    }

    /**
     * Population standard deviation (dividing by N, exactly matching Python's statistics.pstdev).
     */
    fun pstdev(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val m = mean(values)
        var sumSq = 0.0
        for (v in values) {
            val d = v - m
            sumSq += d * d
        }
        return sqrt(sumSq / values.size)
    }

    fun pstdevInt(values: List<Int>): Double {
        if (values.isEmpty()) return 0.0
        val m = meanInt(values)
        var sumSq = 0.0
        for (v in values) {
            val d = v.toDouble() - m
            sumSq += d * d
        }
        return sqrt(sumSq / values.size)
    }

    /**
     * Rational half-up rounding matching Python's _display_tenths:
     * (numerator * 20 + denominator) // (denominator * 2)
     */
    fun displayTenths(angle: Double): Long {
        val d = BigDecimal(angle)
        return d.multiply(BigDecimal.TEN)
            .add(BigDecimal("0.5"))
            .toBigInteger()
            .toLong()
    }

    fun unitVector(vector: List<Double>): List<Double> {
        val mag = sqrt(vector[0] * vector[0] + vector[1] * vector[1] + vector[2] * vector[2])
        return if (mag == 0.0) vector.toList() else vector.map { it / mag }
    }

    /**
     * Rodrigues' rotation formula matching Python's _rotate_gravity.
     * Stationary world vector rotates opposite the board's angular velocity.
     */
    fun rotateGravity(gravity: List<Double>, gyro: List<Double>, dt: Double): List<Double> {
        val rotation = listOf(
            -Math.toRadians(gyro[0]) * dt,
            -Math.toRadians(gyro[1]) * dt,
            -Math.toRadians(gyro[2]) * dt
        )
        val angle = sqrt(rotation[0] * rotation[0] + rotation[1] * rotation[1] + rotation[2] * rotation[2])
        if (angle == 0.0) return gravity.toList()
        val axis = rotation.map { it / angle }
        val cross = listOf(
            axis[1] * gravity[2] - axis[2] * gravity[1],
            axis[2] * gravity[0] - axis[0] * gravity[2],
            axis[0] * gravity[1] - axis[1] * gravity[0]
        )
        val dot = axis[0] * gravity[0] + axis[1] * gravity[1] + axis[2] * gravity[2]
        val cosA = cos(angle)
        val sinA = sin(angle)
        return List(3) { i ->
            gravity[i] * cosA + cross[i] * sinA + axis[i] * dot * (1.0 - cosA)
        }
    }

    fun isClose(a: Double, b: Double, relTol: Double = 1e-12, absTol: Double = 1e-12): Boolean {
        return abs(a - b) <= max(relTol * max(abs(a), abs(b)), absTol)
    }

    fun clamp(value: Double, minVal: Double, maxVal: Double): Double =
        max(minVal, min(maxVal, value))

    fun dotProduct(a: List<Double>, b: List<Double>): Double {
        var sum = 0.0
        val size = min(a.size, b.size)
        for (i in 0 until size) sum += a[i] * b[i]
        return sum
    }

    // -------------------------------------------------------------
    // Pure Kotlin JSON Serialization & Deserialization
    // -------------------------------------------------------------

    fun toJson(value: Any?): String {
        val sb = StringBuilder()
        buildJson(value, sb)
        return sb.toString()
    }

    private fun buildJson(value: Any?, sb: StringBuilder) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(value)
            is Byte, is Short, is Int, is Long -> sb.append(value)
            is Float -> {
                if (value.isNaN() || value.isInfinite()) sb.append("null")
                else sb.append(value.toDouble().toString())
            }
            is Double -> {
                if (value.isNaN() || value.isInfinite()) sb.append("null")
                else sb.append(value.toString())
            }
            is Number -> sb.append(value)
            is String -> {
                sb.append('"')
                for (c in value) {
                    when (c) {
                        '\\' -> sb.append("\\\\")
                        '"' -> sb.append("\\\"")
                        '\b' -> sb.append("\\b")
                        '\u000C' -> sb.append("\\f")
                        '\n' -> sb.append("\\n")
                        '\r' -> sb.append("\\r")
                        '\t' -> sb.append("\\t")
                        else -> {
                            if (c.code in 0x00..0x1F) {
                                sb.append(String.format("\\u%04x", c.code))
                            } else {
                                sb.append(c)
                            }
                        }
                    }
                }
                sb.append('"')
            }
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) sb.append(',')
                    first = false
                    buildJson(k.toString(), sb)
                    sb.append(':')
                    buildJson(v, sb)
                }
                sb.append('}')
            }
            is Collection<*> -> {
                sb.append('[')
                var first = true
                for (item in value) {
                    if (!first) sb.append(',')
                    first = false
                    buildJson(item, sb)
                }
                sb.append(']')
            }
            is Array<*> -> {
                sb.append('[')
                var first = true
                for (item in value) {
                    if (!first) sb.append(',')
                    first = false
                    buildJson(item, sb)
                }
                sb.append(']')
            }
            is IntArray -> {
                sb.append('[')
                for (i in value.indices) {
                    if (i > 0) sb.append(',')
                    sb.append(value[i])
                }
                sb.append(']')
            }
            is DoubleArray -> {
                sb.append('[')
                for (i in value.indices) {
                    if (i > 0) sb.append(',')
                    val v = value[i]
                    if (v.isNaN() || v.isInfinite()) sb.append("null") else sb.append(v)
                }
                sb.append(']')
            }
            is LongArray -> {
                sb.append('[')
                for (i in value.indices) {
                    if (i > 0) sb.append(',')
                    sb.append(value[i])
                }
                sb.append(']')
            }
            else -> buildJson(value.toString(), sb)
        }
    }

    fun parseJson(json: String): Any? {
        val parser = SimpleJsonParser(json)
        return parser.parse()
    }

    private class SimpleJsonParser(private val src: String) {
        private var pos = 0

        fun parse(): Any? {
            skipWhitespace()
            if (pos >= src.length) return null
            val res = parseValue()
            skipWhitespace()
            return res
        }

        private fun skipWhitespace() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        private fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= src.length) return null
            return when (val c = src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't', 'f' -> parseBoolean()
                'n' -> parseNull()
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected char at $pos: '$c'")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            pos++ // skip '{'
            skipWhitespace()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return map
            }
            while (pos < src.length) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                if (pos >= src.length || src[pos] != ':') {
                    throw IllegalArgumentException("Expected ':' after key at $pos")
                }
                pos++ // skip ':'
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                if (pos < src.length && src[pos] == ',') {
                    pos++
                } else if (pos < src.length && src[pos] == '}') {
                    pos++
                    break
                } else {
                    throw IllegalArgumentException("Expected ',' or '}' in object at $pos")
                }
            }
            return map
        }

        private fun parseArray(): List<Any?> {
            val list = ArrayList<Any?>()
            pos++ // skip '['
            skipWhitespace()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return list
            }
            while (pos < src.length) {
                list.add(parseValue())
                skipWhitespace()
                if (pos < src.length && src[pos] == ',') {
                    pos++
                } else if (pos < src.length && src[pos] == ']') {
                    pos++
                    break
                } else {
                    throw IllegalArgumentException("Expected ',' or ']' in array at $pos")
                }
            }
            return list
        }

        private fun parseString(): String {
            if (src[pos] != '"') throw IllegalArgumentException("Expected '\"' at $pos")
            pos++
            val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos++]
                if (c == '"') return sb.toString()
                if (c == '\\') {
                    if (pos >= src.length) throw IllegalArgumentException("Unterminated escape")
                    when (val esc = src[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > src.length) throw IllegalArgumentException("Unterminated unicode escape")
                            val hex = src.substring(pos, pos + 4)
                            sb.append(hex.toInt(16).toChar())
                            pos += 4
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun parseBoolean(): Boolean {
            return if (src.startsWith("true", pos)) {
                pos += 4
                true
            } else if (src.startsWith("false", pos)) {
                pos += 5
                false
            } else {
                throw IllegalArgumentException("Invalid boolean at $pos")
            }
        }

        private fun parseNull(): Any? {
            if (src.startsWith("null", pos)) {
                pos += 4
                return null
            }
            throw IllegalArgumentException("Invalid null at $pos")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (src[pos] == '-') pos++
            while (pos < src.length && src[pos] in '0'..'9') pos++
            var isFloating = false
            if (pos < src.length && src[pos] == '.') {
                isFloating = true
                pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloating = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val numStr = src.substring(start, pos)
            return if (isFloating) {
                numStr.toDouble()
            } else {
                numStr.toLongOrNull() ?: numStr.toDouble()
            }
        }
    }
}
