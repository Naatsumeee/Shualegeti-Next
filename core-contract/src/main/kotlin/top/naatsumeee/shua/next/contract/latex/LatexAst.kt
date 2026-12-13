package top.naatsumeee.shua.next.contract.latex

object LatexAst {
    private val symbols: Map<String, String> = mapOf(
        // 运算
        "times" to "×", "div" to "÷", "pm" to "±", "mp" to "∓", "cdot" to "·",
        "ast" to "∗", "star" to "⋆", "circ" to "∘", "bullet" to "•",
        "oplus" to "⊕", "ominus" to "⊖", "otimes" to "⊗", "odot" to "⊙",
        // 关系
        "ge" to "≥", "geq" to "≥", "le" to "≤", "leq" to "≤", "ne" to "≠", "neq" to "≠",
        "approx" to "≈", "equiv" to "≡", "sim" to "∼", "simeq" to "≃", "cong" to "≅",
        "propto" to "∝", "ll" to "≪", "gg" to "≫", "doteq" to "≐",
        // 希腊字母
        "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ε",
        "varepsilon" to "ε", "zeta" to "ζ", "eta" to "η", "theta" to "θ", "vartheta" to "ϑ",
        "iota" to "ι", "kappa" to "κ", "lambda" to "λ", "mu" to "μ", "nu" to "ν", "xi" to "ξ",
        "pi" to "π", "varpi" to "ϖ", "rho" to "ρ", "varrho" to "ϱ", "sigma" to "σ",
        "varsigma" to "ς", "tau" to "τ", "upsilon" to "υ", "phi" to "φ", "varphi" to "φ",
        "chi" to "χ", "psi" to "ψ", "omega" to "ω",
        "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ", "Xi" to "Ξ",
        "Pi" to "Π", "Sigma" to "Σ", "Upsilon" to "Υ", "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω",
        // 箭头
        "to" to "→", "rightarrow" to "→", "leftarrow" to "←", "gets" to "←",
        "Rightarrow" to "⇒", "Leftarrow" to "⇐", "leftrightarrow" to "↔",
        "Leftrightarrow" to "⇔", "mapsto" to "↦", "uparrow" to "↑", "downarrow" to "↓",
        "longrightarrow" to "⟶", "Longrightarrow" to "⟹",
        // 集合与逻辑
        "in" to "∈", "notin" to "∉", "ni" to "∋", "subset" to "⊂", "supset" to "⊃",
        "subseteq" to "⊆", "supseteq" to "⊇", "cup" to "∪", "cap" to "∩",
        "emptyset" to "∅", "varnothing" to "∅", "forall" to "∀", "exists" to "∃",
        "neg" to "¬", "land" to "∧", "lor" to "∨", "therefore" to "∴", "because" to "∵",
        // 杂项
        "infty" to "∞", "degree" to "°", "angle" to "∠", "perp" to "⊥", "parallel" to "∥",
        "triangle" to "△", "square" to "□", "prime" to "′", "cdots" to "⋯",
        "ldots" to "…", "dots" to "…", "vdots" to "⋮", "ddots" to "⋱",
        "sum" to "∑", "prod" to "∏", "coprod" to "∐", "int" to "∫", "iint" to "∬",
        "oint" to "∮", "iiint" to "∭", "partial" to "∂", "nabla" to "∇",
        // 这几个在 bigOps 里（上下限叠在符号上下方渲染），缺了映射会原样吐出命令名
        "bigcup" to "⋃", "bigcap" to "⋂", "bigoplus" to "⨁", "bigotimes" to "⨂",
        "bigvee" to "⋁", "bigwedge" to "⋀",
        "percent" to "%", "ell" to "ℓ", "hbar" to "ℏ", "Re" to "ℜ", "Im" to "ℑ",
        "aleph" to "ℵ", "dagger" to "†", "S" to "§", "P" to "¶",
        "colon" to ":", "mid" to "∣", "nmid" to "∤", "backslash" to "\\"
    )

    /** 函数名：正体排布，不斜体 */
    private val functions: Set<String> = setOf(
        "sin", "cos", "tan", "cot", "sec", "csc", "arcsin", "arccos", "arctan",
        "sinh", "cosh", "tanh", "coth", "log", "ln", "lg", "exp", "lim", "limsup",
        "liminf", "max", "min", "sup", "inf", "det", "dim", "gcd", "lcm", "deg",
        "arg", "ker", "hom", "mod", "bmod", "pmod", "Pr", "sgn"
    )

    /** 大运算符：行间公式里上下限要归到符号的上下方 */
    private val bigOps: Set<String> = setOf(
        "sum", "prod", "coprod", "int", "iint", "iiint", "oint", "bigcup", "bigcap",
        "bigoplus", "bigotimes", "bigvee", "bigwedge"
    )

    private fun symbol(name: String): String = symbols[name] ?: name

    // ------------------------------------------------------------------
    // 行内：压平成 AnnotatedString
    // ------------------------------------------------------------------

    /** PDF / 纯逻辑层行内数学片段（带字号缩放与基线偏移比例，不依赖 Compose） */
    data class FlatSpan(
        val text: String,
        val scriptOffset: Float = 0f,
        val scale: Float = 1f
    )

    sealed interface TextPiece {
        data class Inline(val text: String) : TextPiece
        data class Display(val math: String) : TextPiece
    }

    fun symbolText(name: String): String = symbol(name)

    fun parseNodes(source: String): List<Node> =
        parseSeq(Cursor(normalizeSource(source)), stopAtBrace = false, stopAtEnvEnd = null)

    fun splitTextAndMath(source: String, allowDisplay: Boolean = true): List<TextPiece> =
        splitSegments(source, allowDisplay).map { seg ->
            when (seg) {
                is Seg.Plain -> TextPiece.Inline(seg.text)
                is Seg.Display -> TextPiece.Display(seg.math)
            }
        }

    /** 将一段纯 LaTeX 源码压平为带上下标偏移信息的 FlatSpan 列表，供 PDF 行内混排使用。 */
    fun flattenToSpans(source: String): List<FlatSpan> {
        val out = mutableListOf<FlatSpan>()
        emitFlatSpans(Cursor(source), offset = 0f, scale = 1f, out = out)
        return out
    }

    /** 将含行内 `$...$` / `\(...\)`（及零散裸 LaTeX 命令）的混排文本转为 FlatSpan 列表。 */
    fun parseInlineMixed(raw: String): List<FlatSpan> {
        val text = normalizeSource(raw).replace("$$", "$")
        val out = mutableListOf<FlatSpan>()
        var i = 0
        val plainBuf = StringBuilder()

        fun flushPlain() {
            if (plainBuf.isNotEmpty()) {
                val chunk = convertBareLatexCommands(plainBuf.toString())
                if (chunk.isNotEmpty()) out += FlatSpan(chunk)
                plainBuf.setLength(0)
            }
        }

        while (i < text.length) {
            val ch = text[i]
            if (ch == '\\' && i + 1 < text.length && text[i + 1] == '$') {
                plainBuf.append('$')
                i += 2
                continue
            }
            if (ch != '$') {
                plainBuf.append(ch)
                i++
                continue
            }
            val close = text.indexOf('$', i + 1)
            if (close < 0) {
                plainBuf.append(text.substring(i))
                break
            }
            flushPlain()
            val math = text.substring(i + 1, close)
            if (math.isNotBlank()) {
                out += flattenToSpans(math)
            }
            i = close + 1
        }
        flushPlain()
        return out
    }

    private val bareLatexCmdRe = Regex("""\\([A-Za-z]+)""")

    private fun convertBareLatexCommands(s: String): String {
        if ('\\' !in s) return s
        // 先处理裸露的 \frac{a}{b} 与 \sqrt{x}，再替换常见符号命令
        var cur = s
        if ("\\frac" in cur || "\\dfrac" in cur || "\\tfrac" in cur || "\\sqrt" in cur || "\\text{" in cur) {
            cur = cur
                .replace(Regex("""\\[dt]?frac\{([^{}]+)\}\{([^{}]+)\}""")) { m ->
                    "${wrapOperand(plain(m.groupValues[1], false))}/${wrapOperand(plain(m.groupValues[2], false))}"
                }
                .replace(Regex("""\\sqrt\{([^{}]+)\}""")) { m ->
                    val inner = plain(m.groupValues[1], false)
                    if (inner.length > 1) "√($inner)" else "√$inner"
                }
                .replace(Regex("""\\text\{([^{}]+)\}"""), "$1")
        }
        return bareLatexCmdRe.replace(cur) { m ->
            val name = m.groupValues[1]
            symbols[name] ?: if (name in functions) name else m.value
        }
    }

    private fun emitFlatSpans(
        c: Cursor,
        offset: Float,
        scale: Float,
        out: MutableList<FlatSpan>
    ) {
        val buf = StringBuilder()
        fun flush() {
            if (buf.isNotEmpty()) {
                out += FlatSpan(buf.toString(), scriptOffset = offset, scale = scale)
                buf.setLength(0)
            }
        }
        while (!c.eof()) {
            when (val ch = c.peek()!!) {
                '\\' -> {
                    c.take()
                    val name = buildString { while (!c.eof() && c.peek()!!.isLetter()) append(c.take()) }
                    if (name.isEmpty()) {
                        if (!c.eof()) {
                            val raw = c.take()
                            buf.append(
                                when (raw) {
                                    '{', '}', '%', '_', '#', '$' -> raw.toString()
                                    ',', ':', ';', ' ', '&', '\\' -> " "
                                    '!' -> ""
                                    else -> raw.toString()
                                }
                            )
                        }
                    } else {
                        when {
                            name == "frac" || name == "dfrac" || name == "tfrac" -> {
                                val a = plain(readGroup(c), false)
                                val b = plain(readGroup(c), false)
                                buf.append(wrapOperand(a)).append('/').append(wrapOperand(b))
                            }
                            name == "binom" || name == "tbinom" || name == "dbinom" -> {
                                val top = plain(readGroup(c), false)
                                val bottom = plain(readGroup(c), false)
                                buf.append("C($top,$bottom)")
                            }
                            name == "sqrt" -> {
                                c.skipSpaces()
                                var index = ""
                                if (c.peek() == '[') {
                                    c.take()
                                    val sb = StringBuilder()
                                    while (!c.eof() && c.peek() != ']') sb.append(c.take())
                                    if (!c.eof()) c.take()
                                    index = plain(sb.toString(), false)
                                }
                                val body = plain(readGroup(c), false)
                                if (index.isNotEmpty()) buf.append(index)
                                buf.append('√')
                                buf.append(if (body.length > 1) "($body)" else body)
                            }
                            name == "text" || name == "mathrm" || name == "mbox" ||
                                name == "operatorname" || name == "textbf" || name == "mathbf" ||
                                name == "mathit" || name == "mathcal" || name == "mathbb" -> {
                                buf.append(plain(readGroup(c), false))
                            }
                            name == "overline" || name == "bar" || name == "vec" || name == "hat" ||
                                name == "dot" || name == "tilde" || name == "underline" || name == "widehat" -> {
                                buf.append(plain(readGroup(c), false))
                            }
                            name == "left" || name == "right" || name == "big" || name == "Big" ||
                                name == "bigg" || name == "Bigg" -> {
                                c.skipSpaces()
                                if (!c.eof()) {
                                    val d = c.take()
                                    if (d == '\\') {
                                        val dn = buildString { while (!c.eof() && c.peek()!!.isLetter()) append(c.take()) }
                                        if (dn.isEmpty() && !c.eof()) buf.append(c.take()) else buf.append(symbol(dn))
                                    } else if (d != '.') {
                                        buf.append(d)
                                    }
                                }
                            }
                            name == "quad" -> buf.append("  ")
                            name == "qquad" -> buf.append("    ")
                            name == "space" -> buf.append(' ')
                            name == "begin" || name == "end" || name == "color" -> { readGroup(c) }
                            name == "displaystyle" || name == "textstyle" || name == "limits" || name == "nolimits" -> Unit
                            functions.contains(name) -> buf.append(name)
                            else -> buf.append(symbol(name))
                        }
                    }
                }
                '^' -> {
                    c.take()
                    flush()
                    val body = readGroup(c)
                    val nextScale = (scale * 0.72f).coerceAtLeast(0.55f)
                    emitFlatSpans(Cursor(body), offset = offset + 0.36f * scale, scale = nextScale, out = out)
                }
                '_' -> {
                    c.take()
                    flush()
                    val body = readGroup(c)
                    val nextScale = (scale * 0.72f).coerceAtLeast(0.55f)
                    emitFlatSpans(Cursor(body), offset = offset - 0.22f * scale, scale = nextScale, out = out)
                }
                '{' -> {
                    c.take()
                    flush()
                    emitFlatSpans(c, offset, scale, out)
                }
                '}' -> {
                    c.take()
                    flush()
                    return
                }
                '&' -> {
                    c.take()
                    buf.append(' ')
                }
                else -> {
                    buf.append(c.take())
                }
            }
        }
        flush()
    }

    private class Cursor(val s: String) {
        var i = 0
        fun eof(): Boolean = i >= s.length
        fun peek(): Char? = if (eof()) null else s[i]
        fun peekAt(offset: Int): Char? {
            val j = i + offset
            return if (j < s.length) s[j] else null
        }
        fun take(): Char = s[i++]
        fun skipSpaces() {
            while (!eof() && s[i] == ' ') i++
        }
    }


    private fun readGroup(c: Cursor): String {
        c.skipSpaces()
        if (c.peek() != '{') {
            if (c.eof()) return ""
            val ch = c.take()
            return if (ch == '\\') {
                buildString { while (!c.eof() && c.peek()!!.isLetter()) append(c.take()) }
            } else ch.toString()
        }
        c.take()
        val sb = StringBuilder()
        var depth = 1
        while (!c.eof()) {
            val ch = c.take()
            when (ch) {
                '{' -> { depth++; sb.append(ch) }
                '}' -> { depth--; if (depth == 0) break else sb.append(ch) }
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /** 取纯文字形态（用于分式压平与括号判断） */
    private fun plain(src: String, italic: Boolean): String {
        val c = Cursor(src)
        val sb = StringBuilder()
        while (!c.eof()) {
            when (val ch = c.peek()!!) {
                '\\' -> {
                    c.take()
                    sb.append(commandPlain(c, italic))
                }
                '{', '}' -> c.take()
                '^' -> { c.take(); sb.append(supPlain(readGroup(c))) }
                '_' -> { c.take(); sb.append(subPlain(readGroup(c))) }
                else -> { c.take(); sb.append(ch) }
            }
        }
        return sb.toString()
    }

    private fun commandPlain(c: Cursor, italic: Boolean): String {
        val name = buildString { while (!c.eof() && c.peek()!!.isLetter()) append(c.take()) }
        if (name.isEmpty()) return if (c.eof()) "" else c.take().toString()
        return when {
            name == "frac" || name == "dfrac" || name == "tfrac" -> {
                val a = plain(readGroup(c), italic)
                val b = plain(readGroup(c), italic)
                "${wrapOperand(a)}/${wrapOperand(b)}"
            }
            name == "binom" || name == "tbinom" || name == "dbinom" -> {
                val top = plain(readGroup(c), italic)
                val bottom = plain(readGroup(c), italic)
                "C($top,$bottom)"
            }
            name == "sqrt" -> {
                c.skipSpaces()
                var idx = ""
                if (c.peek() == '[') {
                    c.take()
                    val sb = StringBuilder()
                    while (!c.eof() && c.peek() != ']') sb.append(c.take())
                    if (!c.eof()) c.take()
                    idx = plain(sb.toString(), italic)
                }
                idx + "√" + plain(readGroup(c), italic)
            }
            name == "text" || name == "mathrm" || name == "mbox" || name == "operatorname" ->
                plain(readGroup(c), false)
            name == "left" || name == "right" || name == "big" || name == "Big" -> {
                c.skipSpaces()
                if (c.eof()) "" else c.take().toString()
            }
            name == "quad" -> " "
            name == "qquad" -> "  "
            functions.contains(name) -> name
            else -> symbol(name)
        }
    }

    private val supMap = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴',
        '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
        'n' to 'ⁿ', 'i' to 'ⁱ', '+' to '⁺', '-' to '⁻', 'x' to 'ˣ', 'o' to 'º'
    )
    private val subMap = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄',
        '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
        '+' to '₊', '-' to '₋', 'n' to 'ₙ', 'i' to 'ᵢ', 'k' to 'ₖ', 'x' to 'ₓ'
    )

    private fun supPlain(t: String): String =
        if (t.isNotEmpty() && t.all { supMap.containsKey(it) }) t.map { supMap.getValue(it) }.joinToString("")
        else "^$t"

    private fun subPlain(t: String): String =
        if (t.isNotEmpty() && t.all { subMap.containsKey(it) }) t.map { subMap.getValue(it) }.joinToString("")
        else "_$t"

    private fun wrapOperand(t: String): String =
        if (t.length > 1 && t.any { it == '+' || it == '-' || it == ' ' }) "($t)" else t

    sealed interface Node {
        /** 普通文字；[roman] 为 true 表示正体（\text、函数名） */
        data class Txt(val text: String, val roman: Boolean = false) : Node
        data class Seq(val items: List<Node>) : Node
        data class Frac(val num: List<Node>, val den: List<Node>) : Node
        data class Root(val index: List<Node>?, val body: List<Node>) : Node
        /** 上下标：base 是底，sup / sub 至少有一个非空 */
        data class Script(val base: List<Node>, val sup: List<Node>?, val sub: List<Node>?) : Node
        data class BigOp(val name: String, val sub: List<Node>?, val sup: List<Node>?) : Node
        data class Delim(val open: String, val body: List<Node>, val close: String) : Node
        /** kind: 0=上划线 1=下划线 2=向量箭头 3=上点 4=上横 5=上尖 */
        data class Accent(val kind: Int, val body: List<Node>) : Node
        /** 间距，单位是 base 字号的倍数 */
        data class Gap(val em: Float) : Node
        /** 环境：kind 0=cases 1=matrix 2=aligned 3=pmatrix 4=vmatrix 5=bmatrix */
        data class Env(val kind: Int, val rows: List<List<List<Node>>>) : Node
    }

    private fun parseSeq(c: Cursor, stopAtBrace: Boolean, stopAtEnvEnd: String?): List<Node> {        val out = mutableListOf<Node>()
        val text = StringBuilder()

        fun flushText() {
            if (text.isNotEmpty()) {
                out += Node.Txt(text.toString())
                text.clear()
            }
        }

        fun push(node: Node) {
            flushText()
            out += node
        }

        while (!c.eof()) {
            val ch = c.peek()!!
            if (stopAtBrace && ch == '}') {
                c.take()
                break
            }
            if (stopAtEnvEnd != null && ch == '\\') {
                // 检测 \end{env}
                val save = c.i
                c.take()
                val name = buildString { while (!c.eof() && c.peek()!!.isLetter()) append(c.take()) }
                if (name == "end") {
                    val env = readGroup(c).trim()
                    if (env == stopAtEnvEnd) return out
                }
                c.i = save
            }

            when (ch) {
                '\\' -> {
                    c.take()
                    val name = buildString { while (!c.eof() && c.peek()!!.isLetter()) append(c.take()) }
                    if (name.isEmpty()) {
                        val raw = if (c.eof()) "" else c.take().toString()
                        when (raw) {
                            "," -> push(Node.Gap(0.17f))
                            ":" -> push(Node.Gap(0.22f))
                            ";" -> push(Node.Gap(0.28f))
                            "!" -> Unit
                            " " -> push(Node.Gap(0.25f))
                            "\\" -> push(Node.Gap(0.5f)) // 非环境里的换行当大间距
                            "{" -> text.append('{')
                            "}" -> text.append('}')
                            "%" -> text.append('%')
                            "_" -> text.append('_')
                            "&" -> text.append(' ')
                            "#" -> text.append('#')
                            else -> text.append(raw)
                        }
                    } else {
                        parseCommand(c, name)?.let { push(it) }
                    }
                }
                '^' -> {
                    c.take()
                    val sup = parseAtom(c)
                    attachScript(out, sup = sup, sub = null, flush = ::flushText, push = ::push)
                }
                '_' -> {
                    c.take()
                    val sub = parseAtom(c)
                    attachScript(out, sup = null, sub = sub, flush = ::flushText, push = ::push)
                }
                '{' -> {
                    c.take()
                    val inner = parseSeq(c, stopAtBrace = true, stopAtEnvEnd = null)
                    push(Node.Seq(inner))
                }
                '}' -> {
                    c.take()
                    if (stopAtBrace) break
                }
                '&' -> {
                    c.take()
                    push(Node.Gap(0.35f))
                }
                '~' -> {
                    c.take()
                    push(Node.Gap(0.3f))
                }
                ' ' -> {
                    c.take()
                    // 数学模式里空格不产生宽度，但连续空格给一点视觉呼吸
                    if (c.peek() == ' ') push(Node.Gap(0.2f))
                }
                else -> {
                    c.take()
                    text.append(ch)
                }
            }
        }
        flushText()
        return out
    }

    private fun attachScript(
        out: MutableList<Node>,
        sup: List<Node>?,
        sub: List<Node>?,
        flush: () -> Unit,
        push: (Node) -> Unit
    ) {
        // 必须先把缓冲区里的文本落地再判断「底数是谁」。
        // 否则 `\int_{0}^{1} x^{2}` 里 x 还在 text 缓冲里，`^{2}` 会误以为
        // 底数还是前面那个积分号，把积分上限 1 覆盖成 2 —— 这就是
        // 「∫₀¹x²dx 渲染成 ∫₀²x dx、∑_{i=1}^{n}i² 渲染成 ∑_{i=1}^{2}i」的根因。
        flush()
        val last = out.lastOrNull()
        // 大运算符（∫ ∑ ∏ ⋃ …）的上下限要贴着符号本身，渲染成符号上下方的小字，
        // 而不是退化成右侧并列的普通上下标。
        if (last is Node.BigOp) {
            out[out.size - 1] = last.copy(
                sup = sup ?: last.sup,
                sub = sub ?: last.sub
            )
            return
        }
        if (last is Node.Script) {
            out[out.size - 1] = last.copy(
                sup = sup ?: last.sup,
                sub = sub ?: last.sub
            )
            return
        }
        if (last != null) {
            out.removeAt(out.size - 1)
            out += Node.Script(listOf(last), sup, sub)
        } else {
            out += Node.Script(emptyList(), sup, sub)
        }
    }

    /** 解析一个原子作为上下标的内容（`{}` 分组或单个字符） */
    private fun parseAtom(c: Cursor): List<Node> {
        c.skipSpaces()
        if (c.eof()) return emptyList()
        if (c.peek() == '{') {
            c.take()
            return parseSeq(c, stopAtBrace = true, stopAtEnvEnd = null)
        }
        val ch = c.take()
        if (ch == '\\') {
            val name = buildString { while (!c.eof() && c.peek()!!.isLetter()) append(c.take()) }
            if (name.isEmpty()) return listOf(Node.Txt(if (c.eof()) "" else c.take().toString()))
            val tmp = mutableListOf<Node>()
            parseCommandInto(tmp, c, name)
            return tmp
        }
        return listOf(Node.Txt(ch.toString()))
    }

    private fun parseCommandInto(out: MutableList<Node>, c: Cursor, name: String) {
        parseCommand(c, name)?.let { out += it }
    }

    private fun parseCommand(c: Cursor, name: String): Node? {
        return when {
            name == "frac" || name == "dfrac" || name == "tfrac" -> {
                val a = groupNodes(c)
                val b = groupNodes(c)
                Node.Frac(a, b)
            }
            name == "binom" || name == "tbinom" || name == "dbinom" -> {
                val top = groupNodes(c)
                val bottom = groupNodes(c)
                Node.Env(3, listOf(listOf(top), listOf(bottom)))
            }
            name == "sqrt" -> {
                var index: List<Node>? = null
                c.skipSpaces()
                if (c.peek() == '[') {
                    c.take()
                    val sb = StringBuilder()
                    while (!c.eof() && c.peek() != ']') sb.append(c.take())
                    if (!c.eof()) c.take()
                    index = parseSeq(Cursor(sb.toString()), stopAtBrace = false, stopAtEnvEnd = null)
                }
                Node.Root(index, groupNodes(c))
            }
            name == "text" || name == "mathrm" || name == "mbox" || name == "operatorname" ->
                Node.Txt(plain(readGroup(c), italic = false), roman = true)
            name == "textbf" || name == "mathbf" ->
                Node.Txt(plain(readGroup(c), italic = false), roman = true)
            name == "mathit" || name == "mathcal" || name == "mathbb" ->
                Node.Txt(plain(readGroup(c), italic = true))
            name == "overline" -> Node.Accent(0, groupNodes(c))
            name == "underline" -> Node.Accent(1, groupNodes(c))
            name == "vec" -> Node.Accent(2, groupNodes(c))
            name == "dot" -> Node.Accent(3, groupNodes(c))
            name == "bar" -> Node.Accent(4, groupNodes(c))
            name == "hat" || name == "widehat" -> Node.Accent(5, groupNodes(c))
            name == "tilde" -> Node.Accent(4, groupNodes(c))
            name == "left" || name == "right" || name == "big" || name == "Big" ||
                name == "bigg" || name == "Bigg" || name == "middle" -> {
                c.skipSpaces()
                if (c.eof()) null
                else {
                    val d = c.take()
                    if (d == '.') null else Node.Txt(d.toString(), roman = true)
                }
            }
            name == "quad" -> Node.Gap(1.0f)
            name == "qquad" -> Node.Gap(2.0f)
            name == "space" -> Node.Gap(0.3f)
            name == "begin" -> parseEnv(c)
            name == "end" -> {
                readGroup(c)
                null
            }
            name == "displaystyle" || name == "textstyle" || name == "limits" ||
                name == "nolimits" -> null
            name == "color" -> {
                readGroup(c)
                null
            }
            bigOps.contains(name) -> Node.BigOp(name, null, null)
            functions.contains(name) -> Node.Txt(name, roman = true)
            else -> Node.Txt(symbol(name), roman = true)
        }
    }

    private fun groupNodes(c: Cursor): List<Node> {
        c.skipSpaces()
        if (c.peek() != '{') {
            return parseAtom(c)
        }
        c.take()
        return parseSeq(c, stopAtBrace = true, stopAtEnvEnd = null)
    }

    private fun parseEnv(c: Cursor): Node? {
        val env = readGroup(c).trim()
        val kind = when (env) {
            "cases" -> 0
            "matrix", "smallmatrix" -> 1
            "aligned", "align", "gathered", "array" -> 2
            "pmatrix" -> 3
            "vmatrix" -> 4
            "bmatrix" -> 5
            else -> 1
        }
        // 收集到 \end{env} 为止的原始源码
        val start = c.i
        var end = -1
        val marker = "\\end{$env}"
        var scan = start
        while (scan < c.s.length) {
            if (c.s.startsWith(marker, scan)) {
                end = scan
                break
            }
            scan++
        }
        val body = if (end >= 0) {
            c.i = end + marker.length
            c.s.substring(start, end)
        } else {
            c.i = c.s.length
            c.s.substring(start)
        }
        // 行用 \\ 切，单元格用 & 切
        val rows = body
            .split(Regex("""\\\\"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { row ->
                row.split('&').map { cell ->
                    val cp = Cursor(cell.trim())
                    parseSeq(cp, stopAtBrace = false, stopAtEnvEnd = null)
                }
            }
        return Node.Env(kind, rows)
    }


    fun normalizeSource(src: String): String {
        var s = src
        // \( ... \) 与 \[ ... \] 是等价写法
        s = s.replace("\\(", "\$").replace("\\)", "\$")
        s = s.replace("\\[", "\$\$").replace("\\]", "\$\$")
        return s
    }

    /**
     * 仅供单元测试：把公式源码的解析结果摊平成可断言的文本。
     *
     * 上下标写成 `底^(上)` / `底_(下)`，大运算符写成 `∫_(下限)^(上限)`。
     * 之所以要这个入口：上下标挂错底数是纯解析层的问题，只有拿到节点树才能稳定断言，
     * 光看截图放大肉眼比对既慢又容易漏（∫₀¹x²dx 曾被渲染成 ∫₀²x dx 正是这么漏掉的）。
     */
    fun debugTree(source: String): String =
        flat(parseSeq(Cursor(normalizeSource(source)), stopAtBrace = false, stopAtEnvEnd = null))

    private fun flat(nodes: List<Node>): String = buildString {
        nodes.forEach { n ->
            when (n) {
                is Node.Txt -> append(n.text)
                is Node.Seq -> append(flat(n.items))
                is Node.Frac -> append("(").append(flat(n.num)).append(")/(").append(flat(n.den)).append(")")
                is Node.Root -> {
                    append("√")
                    n.index?.let { append("[").append(flat(it)).append("]") }
                    append("(").append(flat(n.body)).append(")")
                }
                is Node.Script -> {
                    append(flat(n.base))
                    n.sup?.let { append("^(").append(flat(it)).append(")") }
                    n.sub?.let { append("_(").append(flat(it)).append(")") }
                }
                is Node.BigOp -> {
                    append(symbol(n.name))
                    n.sub?.let { append("_(").append(flat(it)).append(")") }
                    n.sup?.let { append("^(").append(flat(it)).append(")") }
                }
                is Node.Delim -> append(n.open).append(flat(n.body)).append(n.close)
                is Node.Accent -> append("acc").append(n.kind).append("(").append(flat(n.body)).append(")")
                is Node.Gap -> append(" ")
                is Node.Env -> append("env").append(n.kind)
                    .append(n.rows.joinToString(",", "[", "]") { row ->
                        row.joinToString("|") { cell -> flat(cell) }
                    })
            }
        }
    }

    sealed interface Seg {
        data class Plain(val text: String) : Seg
        data class Display(val math: String) : Seg
    }

    fun splitSegments(source: String, allowDisplay: Boolean): List<Seg> {
        var s = normalizeSource(source)
        // 不允许行间公式时，`$$x$$` 退化成行内 `$x$`——否则两个 `$` 会被当成空公式，
        // 后面的公式体反而变成裸露的源码显示出来。
        if (!allowDisplay) s = s.replace("$$", "$")
        if ('$' !in s) return listOf(Seg.Plain(s))
        val out = mutableListOf<Seg>()
        val plain = StringBuilder()
        var i = 0

        fun flush() {
            if (plain.isNotEmpty()) {
                out += Seg.Plain(plain.toString())
                plain.clear()
            }
        }

        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length && s[i + 1] == '$') {
                plain.append('$')
                i += 2
                continue
            }
            if (ch != '$') {
                plain.append(ch)
                i++
                continue
            }
            val display = allowDisplay && i + 1 < s.length && s[i + 1] == '$'
            val open = if (display) i + 2 else i + 1
            val closeToken = if (display) "$$" else "$"
            val close = s.indexOf(closeToken, open)
            if (close < 0) {
                // 未闭合：原样当文字，避免吞掉后半段
                plain.append(s.substring(i))
                i = s.length
                continue
            }
            val math = s.substring(open, close)
            if (display || (allowDisplay && isLongOrComplexFormula(math))) {
                flush()
                out += Seg.Display(math)
            } else {
                // 行内公式保持在段落文字里，用 `$..$` 包回去，稍后由 annotateMixed 处理
                plain.append('$').append(math).append('$')
            }
            i = close + closeToken.length
        }
        flush()
        return out
    }

    fun isLongOrComplexFormula(math: String): Boolean {
        if (math.length >= 28) return true
        return "\\frac" in math || "\\dfrac" in math || "\\tfrac" in math ||
            "\\sqrt" in math || "\\sum" in math || "\\prod" in math ||
            "\\int" in math || "\\begin{" in math
    }


}
