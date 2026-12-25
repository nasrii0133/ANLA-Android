package com.nasrii0133.anla.history

import com.nasrii0133.anla.analysis.DifficultTerm

/**
 * Harici JSON kütüphanesi eklemeden ve JVM birim testlerinde Android org.json stub
 * hatasına takılmadan çalışan saf Kotlin RFC-8259 JSON serileştiricisi.
 *
 * Bozuk JSON, null alanlar, özel karakterler, Türkçe UTF-8 karakterler ve ileri
 * sürüm bilinmeyen alanlar karşısında çökmeden güvenli sonuç üretir.
 */
object HistoryJsonCodec {

    fun encodeStringList(items: List<String>): String {
        val sb = StringBuilder()
        sb.append('[')
        items.forEachIndexed { index, item ->
            if (index > 0) sb.append(',')
            appendJsonString(sb, item)
        }
        sb.append(']')
        return sb.toString()
    }

    fun decodeStringList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val parser = JsonCursor(raw)
            val parsed = parser.parseValue()
            val array = parsed as? List<*> ?: return emptyList()
            array.mapNotNull { value ->
                (value as? String)?.trim()?.takeIf { it.isNotEmpty() }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun encodeDifficultTerms(items: List<DifficultTerm>): String {
        val sb = StringBuilder()
        sb.append('[')
        items.forEachIndexed { index, item ->
            if (index > 0) sb.append(',')
            sb.append("{\"term\":")
            appendJsonString(sb, item.term)
            sb.append(",\"explanation\":")
            appendJsonString(sb, item.explanation)
            sb.append('}')
        }
        sb.append(']')
        return sb.toString()
    }

    fun decodeDifficultTerms(raw: String?): List<DifficultTerm> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val parser = JsonCursor(raw)
            val parsed = parser.parseValue()
            val array = parsed as? List<*> ?: return emptyList()
            array.mapNotNull { entry ->
                val map = entry as? Map<*, *> ?: return@mapNotNull null
                val term = (map["term"] as? String)?.trim().orEmpty()
                val explanation = (map["explanation"] as? String)?.trim().orEmpty()
                if (term.isNotEmpty() && explanation.isNotEmpty()) {
                    DifficultTerm(term = term, explanation = explanation)
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun appendJsonString(sb: StringBuilder, value: String) {
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append("\\u")
                        sb.append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    private class JsonCursor(private val input: String) {
        private var pos: Int = 0
        private val len: Int = input.length

        fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= len) error("Unexpected end of JSON")
            return when (input[pos]) {
                '[' -> parseArray()
                '{' -> parseObject()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> error("Unexpected char '${input[pos]}' at $pos")
            }
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            skipWhitespace()
            val list = mutableListOf<Any?>()
            if (peek(']')) {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWhitespace()
                when {
                    peek(',') -> {
                        pos++
                        skipWhitespace()
                    }

                    peek(']') -> {
                        pos++
                        return list
                    }

                    else -> error("Expected ',' or ']' at $pos")
                }
            }
        }

        private fun parseObject(): Map<String, Any?> {
            expect('{')
            skipWhitespace()
            val map = LinkedHashMap<String, Any?>()
            if (peek('}')) {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                expect(':')
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                when {
                    peek(',') -> {
                        pos++
                        skipWhitespace()
                    }

                    peek('}') -> {
                        pos++
                        return map
                    }

                    else -> error("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < len) {
                val ch = input[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= len) error("Unterminated escape")
                        when (val esc = input[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > len) error("Incomplete unicode escape")
                                val hex = input.substring(pos, pos + 4)
                                pos += 4
                                sb.append(hex.toInt(16).toChar())
                            }

                            else -> error("Invalid escape '\\$esc'")
                        }
                    }

                    else -> sb.append(ch)
                }
            }
            error("Unterminated string")
        }

        private fun parseLiteral(literal: String, value: Any?): Any? {
            if (!input.regionMatches(pos, literal, 0, literal.length)) {
                error("Expected $literal at $pos")
            }
            pos += literal.length
            return value
        }

        private fun parseNumber(): Number {
            val start = pos
            if (peek('-')) pos++
            while (pos < len && input[pos] in '0'..'9') pos++
            var isFloat = false
            if (peek('.')) {
                isFloat = true
                pos++
                while (pos < len && input[pos] in '0'..'9') pos++
            }
            if (pos < len && (input[pos] == 'e' || input[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < len && (input[pos] == '+' || input[pos] == '-')) pos++
                while (pos < len && input[pos] in '0'..'9') pos++
            }
            val token = input.substring(start, pos)
            return if (isFloat) token.toDouble() else token.toLong()
        }

        private fun skipWhitespace() {
            while (pos < len && input[pos] in " \t\r\n") {
                pos++
            }
        }

        private fun expect(expected: Char) {
            if (pos >= len || input[pos] != expected) {
                error("Expected '$expected' at $pos")
            }
            pos++
        }

        private fun peek(expected: Char): Boolean = pos < len && input[pos] == expected
    }
}
