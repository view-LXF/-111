package com.echoguard.shared

/** Strict flat JSON for the small cross-device protocol; no platform stubs. */
object WireJson {
    fun encode(values: Map<String, Any?>): String = values.entries.joinToString(",", "{", "}") {
        quote(it.key) + ":" + when (val v = it.value) {
            null -> "null"
            is Number, is Boolean -> v.toString()
            else -> quote(v.toString())
        }
    }
    fun quote(text: String): String = buildString {
        append('"')
        text.forEach { ch ->
            when (ch) {
                '"' -> append("\\\""); '\\' -> append("\\\\")
                '\n' -> append("\\n"); '\r' -> append("\\r"); '\t' -> append("\\t")
                else -> if (ch.code < 32) append("\\u" + ch.code.toString(16).padStart(4, '0')) else append(ch)
            }
        }
        append('"')
    }
    fun decode(raw: String): Map<String, String> = runCatching {
        require(raw.length <= 8192)
        var i = 0
        fun space() { while (i < raw.length && raw[i].isWhitespace()) i++ }
        fun string(): String {
            require(i < raw.length && raw[i++] == '"')
            val out = StringBuilder()
            while (i < raw.length) {
                val ch = raw[i++]
                if (ch == '"') return out.toString()
                require(ch.code >= 32)
                if (ch != '\\') { out.append(ch); continue }
                require(i < raw.length)
                when (val escape = raw[i++]) {
                    '"', '\\', '/' -> out.append(escape)
                    'n' -> out.append('\n'); 'r' -> out.append('\r'); 't' -> out.append('\t')
                    'b' -> out.append('\b'); 'f' -> out.append('\u000c')
                    'u' -> { require(i + 4 <= raw.length); out.append(raw.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                    else -> error("Invalid JSON escape")
                }
            }
            error("Unterminated JSON string")
        }
        space(); require(i < raw.length && raw[i++] == '{'); space()
        val result = linkedMapOf<String, String>()
        if (i < raw.length && raw[i] != '}') while (true) {
            require(result.size < 32)
            val key = string(); space(); require(i < raw.length && raw[i++] == ':'); space()
            require(!result.containsKey(key))
            val value = if (i < raw.length && raw[i] == '"') string() else {
                val start = i
                while (i < raw.length && raw[i] != ',' && raw[i] != '}') i++
                raw.substring(start, i).trim().also {
                    require(it == "true" || it == "false" || it == "null" ||
                        Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?").matches(it))
                }
            }
            result[key] = value
            space(); require(i < raw.length)
            if (raw[i] != ',') break
            i++; space()
        }
        require(i < raw.length && raw[i++] == '}'); space(); require(i == raw.length)
        result
    }.getOrDefault(emptyMap())
}
