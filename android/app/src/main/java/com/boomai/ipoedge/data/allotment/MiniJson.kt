package com.boomai.ipoedge.data.allotment

/**
 * Tiny dependency-free JSON reader so every parser is a pure function that runs in plain JVM
 * unit tests (org.json is only a stub there). Values: Map<String, Any?>, List<Any?>, String,
 * Double/Long (as Number), Boolean, null.
 */
internal object MiniJson {
    class ParseException(message: String) : Exception(message)

    /** Parses [text]; returns null if it is not valid JSON (or is the JSON literal null). */
    fun parseOrNull(text: String): Any? {
        return try {
            val p = Parser(text)
            p.skipWs()
            val v = p.value()
            p.skipWs()
            if (!p.atEnd()) null else v
        } catch (e: Exception) {
            null
        }
    }

    fun isValid(text: String): Boolean {
        return try {
            val p = Parser(text)
            p.skipWs()
            p.value()
            p.skipWs()
            p.atEnd()
        } catch (e: Exception) {
            false
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun obj(v: Any?): Map<String, Any?>? = v as? Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    fun arr(v: Any?): List<Any?>? = v as? List<Any?>

    /** Case-insensitive key lookup on an object. */
    fun get(o: Map<String, Any?>, vararg keys: String): Any? {
        for (k in keys) {
            if (o.containsKey(k)) return o[k]
        }
        for (k in keys) {
            val hit = o.keys.firstOrNull { it.equals(k, ignoreCase = true) }
            if (hit != null) return o[hit]
        }
        return null
    }

    fun str(v: Any?): String? = when (v) {
        null -> null
        is String -> v
        is Number, is Boolean -> v.toString()
        else -> null
    }

    private class Parser(val s: String) {
        var i = 0
        fun atEnd() = i >= s.length
        fun skipWs() { while (i < s.length && s[i].isWhitespace()) i++ }
        private fun fail(msg: String): Nothing = throw ParseException("$msg at $i")

        fun value(): Any? {
            skipWs()
            if (atEnd()) fail("unexpected end")
            return when (val c = s[i]) {
                '{' -> objectValue()
                '[' -> arrayValue()
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> if (c == '-' || c.isDigit()) number() else fail("unexpected '$c'")
            }
        }

        private fun literal(word: String, v: Any?): Any? {
            if (!s.startsWith(word, i)) fail("bad literal")
            i += word.length
            return v
        }

        private fun number(): Any {
            val start = i
            if (s[i] == '-') i++
            while (i < s.length && (s[i].isDigit() || s[i] in ".eE+-")) i++
            val t = s.substring(start, i)
            return t.toLongOrNull() ?: t.toDoubleOrNull() ?: fail("bad number")
        }

        private fun string(): String {
            i++ // opening quote
            val sb = StringBuilder()
            while (true) {
                if (atEnd()) fail("unterminated string")
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (atEnd()) fail("bad escape")
                        when (val e = s[i++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) fail("bad unicode escape")
                                sb.append(s.substring(i, i + 4).toInt(16).toChar())
                                i += 4
                            }
                            else -> fail("bad escape '$e'")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun arrayValue(): List<Any?> {
            i++
            val out = ArrayList<Any?>()
            skipWs()
            if (!atEnd() && s[i] == ']') { i++; return out }
            while (true) {
                out.add(value())
                skipWs()
                if (atEnd()) fail("unterminated array")
                when (s[i++]) {
                    ',' -> continue
                    ']' -> return out
                    else -> fail("expected , or ]")
                }
            }
        }

        private fun objectValue(): Map<String, Any?> {
            i++
            val out = LinkedHashMap<String, Any?>()
            skipWs()
            if (!atEnd() && s[i] == '}') { i++; return out }
            while (true) {
                skipWs()
                if (atEnd() || s[i] != '"') fail("expected key")
                val k = string()
                skipWs()
                if (atEnd() || s[i++] != ':') fail("expected :")
                out[k] = value()
                skipWs()
                if (atEnd()) fail("unterminated object")
                when (s[i++]) {
                    ',' -> continue
                    '}' -> return out
                    else -> fail("expected , or }")
                }
            }
        }
    }

    /** JSON string literal (with quotes) for building request bodies by hand. */
    fun quote(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c < ' ') sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        return sb.append('"').toString()
    }
}
