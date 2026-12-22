package dev.inkweaver.app.form

/** Why JSON text could not be read. */
internal class JsonError(val problem: Problem) : Exception(problem.name, null, false, false) {
    enum class Problem { SYNTAX, TRUNCATED, TOO_DEEP }
}

/**
 * Minimal strict reader for one JSON value in untrusted text. org.json is only a stub in JVM tests.
 *
 * Yields Map, List, String, Double, Boolean or null. The last duplicate key wins, as in JavaScript.
 * Entries beyond [maxEntries] in one array or object are checked and discarded. A number that
 * overflows is returned as an infinite Double, so callers must check finiteness.
 */
internal class JsonReader(
    private val text: String,
    var position: Int = 0,
    private val maxDepth: Int = 16,
    private val maxEntries: Int = 256,
) {
    fun read(): Any? = value(0)

    private fun fail(): Nothing =
        throw JsonError(if (position >= text.length) JsonError.Problem.TRUNCATED else JsonError.Problem.SYNTAX)

    private fun peek(): Char = if (position < text.length) text[position] else fail()

    private fun skipSpace() {
        while (position < text.length && text[position].let { it == ' ' || it == '\n' || it == '\r' || it == '\t' }) {
            position++
        }
    }

    private fun value(depth: Int): Any? {
        if (depth > maxDepth) throw JsonError(JsonError.Problem.TOO_DEEP)
        skipSpace()
        return when (val c = peek()) {
            '{' -> obj(depth)
            '[' -> array(depth)
            '"' -> string()
            't' -> word("true", true)
            'f' -> word("false", false)
            'n' -> word("null", null)
            else -> if (c == '-' || c in '0'..'9') number() else fail()
        }
    }

    private fun obj(depth: Int): Map<String, Any?> {
        val out = HashMap<String, Any?>()
        position++
        skipSpace()
        if (peek() == '}') { position++; return out }
        while (true) {
            skipSpace()
            if (peek() != '"') fail()
            val key = string()
            skipSpace()
            if (peek() != ':') fail()
            position++
            val v = value(depth + 1)
            if (out.size < maxEntries || key in out) out[key] = v
            if (endOfEntry('}')) return out
        }
    }

    private fun array(depth: Int): List<Any?> {
        val out = ArrayList<Any?>()
        position++
        skipSpace()
        if (peek() == ']') { position++; return out }
        while (true) {
            val v = value(depth + 1)
            if (out.size < maxEntries) out.add(v)
            if (endOfEntry(']')) return out
        }
    }

    private fun endOfEntry(close: Char): Boolean {
        skipSpace()
        return when (peek()) {
            ',' -> { position++; false }
            close -> { position++; true }
            else -> fail()
        }
    }

    private fun word(word: String, result: Any?): Any? {
        for (c in word) {
            if (peek() != c) fail()
            position++
        }
        return result
    }

    private fun string(): String {
        position++
        val out = StringBuilder()
        while (true) {
            val c = peek()
            position++
            when {
                c == '"' -> return out.toString()
                c < ' ' -> { position--; fail() }
                c != '\\' -> out.append(c)
                else -> {
                    val e = peek()
                    position++
                    when (e) {
                        '"', '\\', '/' -> out.append(e)
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'u' -> {
                            var code = 0
                            repeat(4) {
                                val h = peek()
                                val d = when (h) {
                                    in '0'..'9' -> h - '0'
                                    in 'a'..'f' -> h - 'a' + 10
                                    in 'A'..'F' -> h - 'A' + 10
                                    else -> fail()
                                }
                                code = code * 16 + d
                                position++
                            }
                            out.append(code.toChar())
                        }
                        else -> { position--; fail() }
                    }
                }
            }
        }
    }

    private fun number(): Double {
        val start = position
        if (peek() == '-') position++
        if (peek() == '0') position++ else digits()
        if (position < text.length && text[position] == '.') { position++; digits() }
        if (position < text.length && (text[position] == 'e' || text[position] == 'E')) {
            position++
            if (peek() == '+' || peek() == '-') position++
            digits()
        }
        return text.substring(start, position).toDouble()
    }

    private fun digits() {
        if (peek() !in '0'..'9') fail()
        while (position < text.length && text[position] in '0'..'9') position++
    }
}
