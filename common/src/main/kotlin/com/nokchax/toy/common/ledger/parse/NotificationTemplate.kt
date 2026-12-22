package com.nokchax.toy.common.ledger.parse

import com.nokchax.toy.common.function.trimToNull
import java.util.concurrent.ConcurrentHashMap

class NotificationTemplate private constructor(
    val pattern: String,
    private val regex: Regex,
    val variables: List<TemplateVariable>,
) {
    fun match(body: String): Map<String, String>? {
        val matched = regex.matchEntire(normalize(body)) ?: return null
        return variables.mapIndexed { i, variable -> variable.name to matched.groupValues[i + 1].trim() }.toMap()
    }

    fun variable(name: String): TemplateVariable? = variables.firstOrNull { it.name == name }

    companion object {
        const val PATTERN_LENGTH = 1000
        private const val CACHE_SIZE = 1000
        private val CACHE = ConcurrentHashMap<String, NotificationTemplate>()

        /** 문자 앱이 연락처 이름 앞뒤에 붙이는 방향 제어 문자 등 보이지 않는 글자 */
        private val INVISIBLE = Regex("""[\u200B-\u200F\u202A-\u202E\u2066-\u2069]""")

        fun visible(body: String): String = INVISIBLE.replace(body, "").trim()

        fun normalize(body: String): String = INVISIBLE.replace(body, "").replace("\r", "").trim()

        fun compile(pattern: String): NotificationTemplate = CACHE[pattern] ?: build(pattern).also { if (CACHE.size < CACHE_SIZE) CACHE[pattern] = it }

        private fun build(pattern: String): NotificationTemplate {
            val text = normalize(pattern)
            val compiled = TemplateCompiler(text).compile()
            return NotificationTemplate(text, compiled.regex, compiled.variables)
        }
    }
}

data class TemplateVariable(
    val name: String,
    val hint: String?,
    val regex: String,
) {
    companion object {
        private val NAME = Regex("""[A-Za-z][A-Za-z0-9]*""")

        fun of(placeholder: String): TemplateVariable {
            val name = placeholder.substringBefore(':').trim()
            val hint = placeholder.substringAfter(':', "").trimToNull()
            if (!NAME.matches(name)) throw InvalidTemplateException.invalidVariableName(placeholder)
            return TemplateVariable(name, hint, VariableType.regexOf(name))
        }
    }
}

private enum class VariableType(
    val variableName: String,
    val regex: String,
) {
    AMOUNT("amount", """(\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+(?:\.\d+)?)"""),
    INSTALLMENTS("installments", """(일시불|\d{1,2}\s?개월)"""),
    DATETIME("datetime", """(\d{1,2}[/.-]\d{1,2}\s*\d{1,2}:\d{2}(?::\d{2})?|\d{1,2}월\s*\d{1,2}일\s*\d{1,2}:\d{2})"""),
    CURRENCY("currency", """([A-Z]{3}|달러|원)"""),
    MERCHANT("merchant", """([^\n]+)"""),
    CUMULATIVE("cumulative", """([\s\S]*?)"""),
    ;

    companion object {
        private const val LAZY_LINE = """([^\n]+?)"""

        fun regexOf(name: String): String = entries.firstOrNull { it.variableName == name }?.regex ?: LAZY_LINE
    }
}

private class CompiledPattern(
    val regex: Regex,
    val variables: List<TemplateVariable>,
)

private class TemplateCompiler(
    private val text: String,
) {
    private val regex = StringBuilder()
    private val variables = mutableListOf<TemplateVariable>()
    private var wildcards = 0
    private var position = 0

    init {
        if (text.isEmpty()) throw InvalidTemplateException.empty()
        if (text.length > NotificationTemplate.PATTERN_LENGTH) throw InvalidTemplateException.tooLong(NotificationTemplate.PATTERN_LENGTH)
    }

    fun compile(): CompiledPattern {
        while (position < text.length) readNext()
        if (wildcards > MAX_WILDCARDS) throw InvalidTemplateException.tooManyWildcards(MAX_WILDCARDS)
        return CompiledPattern(Regex(regex.toString()), variables)
    }

    private fun readNext() {
        val c = text[position]
        when {
            c == '{' -> readPlaceholder()
            c == '}' -> throw InvalidTemplateException.unmatchedClose()
            c.isWhitespace() -> readWhitespace()
            else -> readLiteral(c)
        }
    }

    private fun readPlaceholder() {
        val end = text.indexOf('}', position)
        if (end < 0) throw InvalidTemplateException.unclosedBrace(text.substring(position))
        addPlaceholder(text.substring(position + 1, end).trim())
        position = end + 1
    }

    private fun addPlaceholder(placeholder: String) {
        if (placeholder == WILDCARD) return addWildcard()
        val variable = TemplateVariable.of(placeholder)
        if (variables.any { it.name == variable.name }) throw InvalidTemplateException.duplicateVariable(variable.name)
        variables += variable
        regex.append(variable.regex)
    }

    private fun addWildcard() {
        wildcards++
        regex.append(ANYTHING)
    }

    private fun readWhitespace() {
        while (position < text.length && text[position].isWhitespace()) position++
        regex.append("""\s+""")
    }

    private fun readLiteral(c: Char) {
        regex.append(Regex.escape(c.toString()))
        position++
    }

    companion object {
        private const val MAX_WILDCARDS = 6
        private const val WILDCARD = "*"
        private const val ANYTHING = """[\s\S]*?"""
    }
}
