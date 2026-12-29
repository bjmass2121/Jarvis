package com.bhupendra.jarvis

/** Turns LaTeX that AI models sometimes write ($H_2O$, $$...$$, \frac, \xrightarrow ...) into readable Unicode text. */
object MathText {
    private val syms = linkedMapOf(
        "\\times" to "×", "\\cdot" to "·", "\\div" to "÷", "\\pm" to "±", "\\mp" to "∓", "\\leq" to "≤", "\\le" to "≤", "\\geq" to "≥", "\\ge" to "≥",
        "\\neq" to "≠", "\\ne" to "≠", "\\approx" to "≈", "\\infty" to "∞", "\\rightarrow" to "→", "\\longrightarrow" to "⟶", "\\to" to "→", "\\leftarrow" to "←",
        "\\Rightarrow" to "⇒", "\\Leftarrow" to "⇐", "\\leftrightarrow" to "↔", "\\rightleftharpoons" to "⇌", "\\uparrow" to "↑", "\\downarrow" to "↓",
        "\\Delta" to "Δ", "\\delta" to "δ", "\\alpha" to "α", "\\beta" to "β", "\\gamma" to "γ", "\\theta" to "θ", "\\lambda" to "λ", "\\mu" to "μ", "\\pi" to "π",
        "\\sigma" to "σ", "\\omega" to "ω", "\\Omega" to "Ω", "\\phi" to "φ", "\\rho" to "ρ", "\\tau" to "τ", "\\epsilon" to "ε", "\\sum" to "∑", "\\int" to "∫",
        "\\partial" to "∂", "\\nabla" to "∇", "\\circ" to "°", "\\degree" to "°", "\\angle" to "∠", "\\in" to "∈", "\\cup" to "∪", "\\cap" to "∩", "\\forall" to "∀",
        "\\exists" to "∃", "\\therefore" to "∴", "\\because" to "∵", "\\propto" to "∝", "\\equiv" to "≡", "\\sim" to "∼", "\\ldots" to "…", "\\dots" to "…",
        "\\hbar" to "ħ", "\\%" to "%", "\\&" to "&", "\\_" to "_")
    private val symRegex = syms.entries.sortedByDescending { it.key.length }.map { Regex(Regex.escape(it.key) + "(?![A-Za-z])") to it.value }
    private val sub = "0123456789+-=()aehijklmnoprstuvx".toList().zip("₀₁₂₃₄₅₆₇₈₉₊₋₌₍₎ₐₑₕᵢⱼₖₗₘₙₒₚᵣₛₜᵤᵥₓ".toList()).toMap()
    private val sup = "0123456789+-=()abcdefghijklmnoprstuvwxyz".toList().zip("⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁼⁽⁾ᵃᵇᶜᵈᵉᶠᵍʰⁱʲᵏˡᵐⁿᵒᵖʳˢᵗᵘᵛʷˣʸᶻ".toList()).toMap()

    private fun script(x: String, m: Map<Char, Char>, marker: String): String =
        if (x.isNotEmpty() && x.all { it in m }) x.map { m[it]!! }.joinToString("") else marker + (if (x.length > 1) "($x)" else x)

    private fun wrap(a: String) = if (a.length <= 1 || a.all { it.isLetterOrDigit() }) a else "($a)"

    fun latex(src: String): String {
        var s = src.trim()
        repeat(4) { s = Regex("\\\\(?:text|mathrm|mathbf|textbf|mathit|operatorname|mathsf|boldsymbol|bf)\\s*\\{([^{}]*)\\}").replace(s) { it.groupValues[1] } }
        s = Regex("\\\\xrightarrow\\s*(?:\\[([^\\]]*)\\])?\\s*\\{([^{}]*)\\}").replace(s) { m ->
            " —(" + m.groupValues[2] + (if (m.groupValues[1].isNotBlank()) ", " + m.groupValues[1] else "") + ")→ "
        }
        for ((r, v) in symRegex) s = r.replace(s) { v }
        s = Regex("\\\\left|\\\\right|\\\\displaystyle|\\\\,|\\\\;|\\\\!|\\\\quad|\\\\qquad").replace(s, " ")
        s = Regex("_\\{([^{}]*)\\}|_([A-Za-z0-9])").replace(s) { m -> script(m.groupValues[1].ifEmpty { m.groupValues[2] }, sub, "_") }
        s = Regex("\\^\\{([^{}]*)\\}|\\^([A-Za-z0-9+\\-])").replace(s) { m -> script(m.groupValues[1].ifEmpty { m.groupValues[2] }, sup, "^") }
        repeat(3) { s = Regex("\\\\frac\\s*\\{([^{}]*)\\}\\s*\\{([^{}]*)\\}").replace(s) { m -> wrap(m.groupValues[1]) + "/" + wrap(m.groupValues[2]) } }
        s = Regex("\\\\sqrt\\s*\\{([^{}]*)\\}").replace(s) { "√(" + it.groupValues[1] + ")" }
        s = s.replace("{", "").replace("}", "").replace("\\", "")
        return s.replace(Regex("[ \\t]+"), " ").trim()
    }

    /** Display math becomes its own line wrapped in \u0001 ... \u0002 so the screen can centre it. */
    fun convert(text: String): String {
        var t = text
        t = Regex("\\$\\$(.+?)\\$\\$", RegexOption.DOT_MATCHES_ALL).replace(t) { "\n\u0001" + latex(it.groupValues[1]) + "\u0002\n" }
        t = Regex("\\\\\\[(.+?)\\\\\\]", RegexOption.DOT_MATCHES_ALL).replace(t) { "\n\u0001" + latex(it.groupValues[1]) + "\u0002\n" }
        t = Regex("\\\\\\((.+?)\\\\\\)", RegexOption.DOT_MATCHES_ALL).replace(t) { latex(it.groupValues[1]) }
        t = Regex("\\$([^$\\n]{1,200}?)\\$").replace(t) { m -> if (Regex("[\\\\_^{}]").containsMatchIn(m.groupValues[1])) latex(m.groupValues[1]) else m.value }
        return t
    }
}
