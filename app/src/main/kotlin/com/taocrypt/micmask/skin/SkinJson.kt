package com.taocrypt.micmask.skin

/**
 * .mkxs 皮肤用的最小 JSON 解析器（纯 Kotlin，可单测；不用 org.json 是为了在解析时就限制嵌套深度与长度，且 JVM 单测可直接跑）。
 * 结果：Map<String, Any?> / List<Any?> / String / Double / Boolean / null。不做任何表达式求值。
 */
class SkinJsonException(msg: String) : Exception(msg)

object SkinJson {
    const val MAX_DEPTH = 32
    const val MAX_CHARS = 512 * 1024

    fun parse(s: String, maxDepth: Int = MAX_DEPTH, maxChars: Int = MAX_CHARS): Any? {
        if (s.length > maxChars) throw SkinJsonException("too long")
        val p = P(s, maxDepth)
        p.ws(); val v = p.value(0); p.ws()
        if (p.i != s.length) throw SkinJsonException("trailing data at ${p.i}")
        return v
    }

    private class P(val s: String, val maxDepth: Int) {
        var i = 0
        fun ws() { while (i < s.length && (s[i] == ' ' || s[i] == '\n' || s[i] == '\r' || s[i] == '\t' || s[i] == '\uFEFF')) i++ }
        fun err(m: String): Nothing = throw SkinJsonException("$m at $i")
        fun value(d: Int): Any? {
            if (d > maxDepth) err("nesting too deep")
            if (i >= s.length) err("unexpected end")
            return when (val c = s[i]) {
                '{' -> obj(d)
                '[' -> arr(d)
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> if (c == '-' || c in '0'..'9') num() else err("unexpected '$c'")
            }
        }
        fun lit(w: String, v: Any?): Any? { if (!s.startsWith(w, i)) err("bad literal"); i += w.length; return v }
        fun obj(d: Int): Map<String, Any?> {
            i++; val m = LinkedHashMap<String, Any?>(); ws()
            if (i < s.length && s[i] == '}') { i++; return m }
            while (true) {
                ws(); if (i >= s.length || s[i] != '"') err("expected key")
                val k = str(); ws()
                if (i >= s.length || s[i] != ':') err("expected ':'"); i++; ws()
                m[k] = value(d + 1); ws()
                if (i >= s.length) err("unexpected end")
                when (s[i]) { ',' -> i++; '}' -> { i++; return m }; else -> err("expected ',' or '}'") }
            }
        }
        fun arr(d: Int): List<Any?> {
            i++; val l = ArrayList<Any?>(); ws()
            if (i < s.length && s[i] == ']') { i++; return l }
            while (true) {
                ws(); l += value(d + 1); ws()
                if (i >= s.length) err("unexpected end")
                when (s[i]) { ',' -> i++; ']' -> { i++; return l }; else -> err("expected ',' or ']'") }
            }
        }
        fun str(): String {
            i++; val b = StringBuilder()
            while (true) {
                if (i >= s.length) err("unterminated string")
                val c = s[i++]
                when {
                    c == '"' -> return b.toString()
                    c == '\\' -> {
                        if (i >= s.length) err("bad escape")
                        when (val e = s[i++]) {
                            '"' -> b.append('"'); '\\' -> b.append('\\'); '/' -> b.append('/')
                            'b' -> b.append('\b'); 'f' -> b.append('\u000C'); 'n' -> b.append('\n'); 'r' -> b.append('\r'); 't' -> b.append('\t')
                            'u' -> { if (i + 4 > s.length) err("bad \\u"); b.append(s.substring(i, i + 4).toIntOrNull(16)?.toChar() ?: err("bad \\u")); i += 4 }
                            else -> err("bad escape '$e'")
                        }
                    }
                    c < ' ' -> err("control char in string")
                    else -> b.append(c)
                }
            }
        }
        fun num(): Double {
            val st = i
            if (s[i] == '-') i++
            while (i < s.length && (s[i].isDigit() || s[i] == '.' || s[i] == 'e' || s[i] == 'E' || s[i] == '+' || s[i] == '-')) i++
            return s.substring(st, i).toDoubleOrNull()?.takeIf { it.isFinite() } ?: err("bad number")
        }
    }
}

/** 读 JSON 的小工具 */
@Suppress("UNCHECKED_CAST")
internal object J {
    fun obj(v: Any?): Map<String, Any?>? = v as? Map<String, Any?>
    fun arr(v: Any?): List<Any?>? = v as? List<Any?>
    fun str(v: Any?): String? = v as? String
    fun num(v: Any?): Double? = v as? Double
    fun bool(v: Any?): Boolean? = v as? Boolean
    fun nums(v: Any?): DoubleArray? = arr(v)?.let { l -> if (l.all { it is Double }) DoubleArray(l.size) { l[it] as Double } else null }
}
