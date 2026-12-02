package app.earix.data

/**
 * Escaping for the line-based values stored in preferences (listening history
 * and the saved playback queue). Plain, dependency-free and round-trippable, so
 * a song title containing a separator cannot corrupt a stored list.
 */
object PrefsCodec {
    fun escape(value: String): String {
        val out = StringBuilder(value.length + 8)
        for (ch in value) {
            when (ch) {
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '|' -> out.append("\\p")
                else -> out.append(ch)
            }
        }
        return out.toString()
    }

    fun unescape(value: String): String {
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch != '\\' || i == value.lastIndex) {
                out.append(ch)
                i++
                continue
            }
            when (val next = value[i + 1]) {
                '\\' -> out.append('\\')
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                't' -> out.append('\t')
                'p' -> out.append('|')
                else -> {
                    out.append('\\')
                    out.append(next)
                }
            }
            i += 2
        }
        return out.toString()
    }

    /** Splits on an unescaped [separator] and unescapes each field. */
    fun splitFields(
        line: String,
        separator: Char = '|',
    ): List<String> {
        val fields = mutableListOf<String>()
        val current = StringBuilder()
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '\\' && i < line.lastIndex -> {
                    current.append(ch).append(line[i + 1])
                    i += 2
                }
                ch == separator -> {
                    fields.add(unescape(current.toString()))
                    current.setLength(0)
                    i++
                }
                else -> {
                    current.append(ch)
                    i++
                }
            }
        }
        fields.add(unescape(current.toString()))
        return fields
    }
}
