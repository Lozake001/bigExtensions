package eu.kanade.tachiyomi.extension.pt.mangastop

internal object AntiScrape {
    fun evaluate(code: String): Long {
        val open = code.indexOf('{')
        val close = code.lastIndexOf('}')
        require(open >= 0 && close > open) { "desafio inesperado" }

        val vars = HashMap<String, Long>()
        var result = 0L
        for (raw in code.substring(open + 1, close).split(';')) {
            val stmt = raw.trim()
            if (stmt.isEmpty()) continue
            when {
                stmt.startsWith("var ") -> {
                    val decl = stmt.removePrefix("var ").trim()
                    val eq = decl.indexOf('=')
                    require(eq > 0) { "declaração inválida" }
                    vars[decl.substring(0, eq).trim()] = Expr(decl.substring(eq + 1), vars).parse()
                }
                stmt.startsWith("return ") -> result = Expr(stmt.removePrefix("return ").trim(), vars).parse()
                else -> {
                    val eq = stmt.indexOf('=')
                    require(eq > 0) { "atribuição inválida" }
                    vars[stmt.substring(0, eq).trim()] = Expr(stmt.substring(eq + 1), vars).parse()
                }
            }
        }
        return result
    }

    private class Expr(private val s: String, private val vars: Map<String, Long>) {
        private var i = 0

        fun parse(): Long {
            val v = or()
            ws()
            require(i == s.length) { "sobra no desafio" }
            return v
        }

        private fun ws() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        private fun or(): Long {
            var v = xor()
            while (true) {
                ws()
                if (i < s.length && s[i] == '|') {
                    i++
                    v = v or xor()
                } else {
                    return v
                }
            }
        }

        private fun xor(): Long {
            var v = and()
            while (true) {
                ws()
                if (i < s.length && s[i] == '^') {
                    i++
                    v = v xor and()
                } else {
                    return v
                }
            }
        }

        private fun and(): Long {
            var v = add()
            while (true) {
                ws()
                if (i < s.length && s[i] == '&') {
                    i++
                    v = v and add()
                } else {
                    return v
                }
            }
        }

        private fun add(): Long {
            var v = mul()
            while (true) {
                ws()
                if (i < s.length && (s[i] == '+' || s[i] == '-')) {
                    val op = s[i++]
                    val r = mul()
                    v = if (op == '+') v + r else v - r
                } else {
                    return v
                }
            }
        }

        private fun mul(): Long {
            var v = primary()
            while (true) {
                ws()
                if (i < s.length && s[i] == '*') {
                    i++
                    v *= primary()
                } else {
                    return v
                }
            }
        }

        private fun primary(): Long {
            ws()
            require(i < s.length) { "fim inesperado" }
            val c = s[i]
            if (c == '(') {
                i++
                val v = or()
                ws()
                require(i < s.length && s[i] == ')') { "falta )" }
                i++
                return v
            }
            if (c.isDigit()) {
                val start = i
                if (c == '0' && i + 1 < s.length && (s[i + 1] == 'x' || s[i + 1] == 'X')) {
                    i += 2
                    while (i < s.length && s[i].isLetterOrDigit()) i++
                    return s.substring(start + 2, i).toLong(16)
                }
                while (i < s.length && s[i].isDigit()) i++
                return s.substring(start, i).toLong()
            }
            require(c.isLetter() || c == '_' || c == '$') { "token inválido: $c" }
            val start = i
            while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '_' || s[i] == '$')) i++
            return vars[s.substring(start, i)] ?: error("variável desconhecida")
        }
    }
}
