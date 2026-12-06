package com.kotlysh.core

/**
 * One complete literal Bash word, including its quoting. Insert the result into
 * command source outside existing quotes; it is not escaped string contents.
 * NUL and unpaired UTF-16 surrogates cannot cross its UTF-8 transport.
 */
fun shLiteral(value: String): String {
    require('\u0000' !in value) { "A shell argument cannot contain NUL" }
    require(value.firstUnpairedSurrogateIndex() < 0) {
        "A shell argument cannot contain an unpaired UTF-16 surrogate"
    }
    return buildString {
        append('\'')
        for (character in value) {
            when (character) {
                '\'' -> append("'\"'\"'")
                // Keep data line endings outside script indentation normalization.
                '\r' -> append("'$'\\r''")
                '\n' -> append("'$'\\n''")
                else -> append(character)
            }
        }
        append('\'')
    }
}

/** A complete Python string expression. Insert outside existing string quotes. */
fun pythonLiteral(value: String): String = quotedStringLiteral(value)

/** A complete JavaScript string expression. Insert outside existing string quotes. */
fun jsLiteral(value: String): String = quotedStringLiteral(value)

/**
 * A complete Ruby UTF-8 string expression. Insert outside existing string quotes.
 * Escapes `#` so `#{...}`, `#$var`, and `#@var` remain literal data.
 * Unpaired UTF-16 surrogates are rejected because Ruby UTF-8 string literals forbid them.
 */
fun rubyLiteral(value: String): String {
    require(value.firstUnpairedSurrogateIndex() < 0) {
        "A Ruby string literal cannot contain an unpaired UTF-16 surrogate"
    }
    return quotedStringLiteral(value, escapeHash = true)
}

private fun quotedStringLiteral(value: String, escapeHash: Boolean = false): String = buildString {
    append('"')
    for (index in value.indices) {
        val character = value[index]
        when (character) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '#' -> if (escapeHash) append("\\#") else append('#')
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            else -> if (character < ' ' || character == '\u2028' || character == '\u2029' || value.isUnpairedSurrogateAt(index)) {
                append("\\u")
                append(character.code.toString(16).padStart(4, '0'))
            } else {
                append(character)
            }
        }
    }
    append('"')
}
