package dev.bishnoi.forgelog.core.db

/**
 * Splits a multi-statement SQL script (what expo-sqlite's `execAsync` / `sqlite3_exec` accept)
 * into single statements, because the androidx.sqlite driver prepares one statement at a time.
 *
 * Follows `sqlite3_complete`: semicolons inside string/identifier quotes and comments do not end
 * a statement, and inside `CREATE TRIGGER ... BEGIN ... END` only `END;` does. Statement text is
 * kept verbatim (comments included) so `sqlite_master.sql` is byte-identical to what
 * `sqlite3_exec` would store. Fragments that contain only whitespace/comments are dropped.
 */
object SqlScript {
    fun split(script: String): List<String> = Splitter(script).run()

    private class Splitter(private val script: String) {
        private val statements = ArrayList<String>()
        private val n = script.length
        private var start = 0
        private var i = 0
        private var hasToken = false

        // Trigger tracking: remember the first tokens to recognise CREATE [TEMP] TRIGGER.
        private val firstWords = ArrayList<String>(FIRST_WORDS_TRACKED)
        private var inTriggerBody = false
        private var lastWord = ""

        fun run(): List<String> {
            while (i < n) {
                val c = script[i]
                when {
                    c == '-' && startsWith("--") -> skipLineComment()
                    c == '/' && startsWith("/*") -> skipBlockComment()
                    c == '\'' || c == '"' || c == '`' -> {
                        hasToken = true
                        i = skipQuoted(script, i, c)
                        lastWord = ""
                    }
                    c == '[' -> {
                        hasToken = true
                        while (i < n && script[i] != ']') i++
                        i++
                        lastWord = ""
                    }
                    c == ';' -> endOfStatement()
                    c.isWhitespace() -> i++
                    c.isLetterOrDigit() || c == '_' -> readWord()
                    else -> {
                        hasToken = true
                        lastWord = ""
                        i++
                    }
                }
            }
            flush(n)
            return statements
        }

        private fun startsWith(prefix: String) = script.startsWith(prefix, i)

        private fun skipLineComment() {
            while (i < n && script[i] != '\n') i++
        }

        private fun skipBlockComment() {
            i += 2
            while (i + 1 < n && !(script[i] == '*' && script[i + 1] == '/')) i++
            i = minOf(n, i + 2)
        }

        private fun endOfStatement() {
            if (inTriggerBody && !lastWord.equals("END", ignoreCase = true)) {
                lastWord = ""
            } else {
                flush(i)
            }
            i++
        }

        private fun readWord() {
            hasToken = true
            val wordStart = i
            while (i < n && (script[i].isLetterOrDigit() || script[i] == '_')) i++
            val word = script.substring(wordStart, i)
            lastWord = word
            if (firstWords.size < FIRST_WORDS_TRACKED) {
                firstWords.add(word.uppercase())
                if (firstWords.contains("CREATE") && firstWords.contains("TRIGGER")) inTriggerBody = true
            }
        }

        private fun flush(end: Int) {
            if (hasToken) statements.add(script.substring(start, end).trim())
            start = end + 1
            hasToken = false
            firstWords.clear()
            inTriggerBody = false
            lastWord = ""
        }
    }

    private const val FIRST_WORDS_TRACKED = 4

    private fun skipQuoted(script: String, from: Int, quote: Char): Int {
        var i = from + 1
        while (i < script.length) {
            if (script[i] == quote) {
                if (i + 1 < script.length && script[i + 1] == quote) {
                    i += 2
                    continue
                }
                return i + 1
            }
            i++
        }
        return i
    }
}
