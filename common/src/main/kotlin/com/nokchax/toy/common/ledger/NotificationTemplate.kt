package com.nokchax.toy.common.ledger

import com.nokchax.toy.common.exception.botError
import java.util.concurrent.ConcurrentHashMap

class NotificationTemplate private constructor(
    val pattern: String,
    private val regex: Regex,
    val variables: List<TemplateVariable>,
) {
    fun match(body: String): Map<String, String>? {
        val m = regex.matchEntire(normalize(body)) ?: return null
        return variables.mapIndexed { i, v -> v.name to m.groupValues[i + 1].trim() }.toMap()
    }

    fun variable(name: String): TemplateVariable? = variables.firstOrNull { it.name == name }

    companion object {
        const val PATTERN_LENGTH = 1000
        private const val MAX_WILDCARDS = 6
        private val VARIABLE_NAME = Regex("""[A-Za-z][A-Za-z0-9]*""")
        private val CACHE = ConcurrentHashMap<String, NotificationTemplate>()

        private const val AMOUNT = """(\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+(?:\.\d+)?)"""
        private const val INSTALLMENTS = """(일시불|\d{1,2}\s?개월)"""
        private const val DATETIME = """(\d{1,2}[/.-]\d{1,2}\s*\d{1,2}:\d{2}(?::\d{2})?|\d{1,2}월\s*\d{1,2}일\s*\d{1,2}:\d{2})"""
        private const val CURRENCY = """([A-Z]{3}|달러|원)"""
        private const val GREEDY_LINE = """([^\n]+)"""
        private const val LAZY_LINE = """([^\n]+?)"""
        private const val ANYTHING = """[\s\S]*?"""

        fun normalize(body: String): String = NotificationParser.INVISIBLE.replace(body, "").replace("\r", "").trim()

        fun compile(pattern: String): NotificationTemplate = CACHE[pattern] ?: build(pattern).also { if (CACHE.size < 1000) CACHE[pattern] = it }

        private fun build(pattern: String): NotificationTemplate {
            val text = normalize(pattern)
            if (text.isEmpty()) botError("템플릿이 비었다옹")
            if (text.length > PATTERN_LENGTH) botError("템플릿이 ${PATTERN_LENGTH}자를 넘는다옹")

            val regex = StringBuilder()
            val variables = mutableListOf<TemplateVariable>()
            var wildcards = 0
            var i = 0
            while (i < text.length) {
                val c = text[i]
                when {
                    c == '{' -> {
                        val end = text.indexOf('}', i)
                        if (end < 0) botError("템플릿의 { 가 닫히지 않았다옹: ${text.substring(i).take(20)}")
                        val inner = text.substring(i + 1, end).trim()
                        if (inner == "*") {
                            wildcards++
                            regex.append(ANYTHING)
                        } else {
                            val variable = variable(inner)
                            if (variables.any { it.name == variable.name }) botError("템플릿 변수 {${variable.name}} 가 두 번 나온다옹")
                            variables += variable
                            regex.append(variable.regex)
                        }
                        i = end + 1
                    }

                    c == '}' -> botError("템플릿에 짝 없는 } 가 있다옹")

                    // 텔레그램 명령으로 넣으면 줄바꿈이 공백이 되므로 공백 · 줄바꿈을 같게 본다
                    c.isWhitespace() -> {
                        while (i < text.length && text[i].isWhitespace()) i++
                        regex.append("""\s+""")
                    }

                    else -> {
                        regex.append(Regex.escape(c.toString()))
                        i++
                    }
                }
            }
            if (wildcards > MAX_WILDCARDS) botError("{*} 는 ${MAX_WILDCARDS}개까지만 쓴다옹")
            return NotificationTemplate(text, Regex(regex.toString()), variables)
        }

        private fun variable(inner: String): TemplateVariable {
            val name = inner.substringBefore(':').trim()
            val hint = inner.substringAfter(':', "").trim().ifEmpty { null }
            if (!VARIABLE_NAME.matches(name)) botError("템플릿 변수 이름은 영문 · 숫자다옹: {$inner}")
            val regex = when (name) {
                "amount" -> AMOUNT
                "installments" -> INSTALLMENTS
                "datetime" -> DATETIME
                "currency" -> CURRENCY
                "merchant" -> GREEDY_LINE
                else -> LAZY_LINE
            }
            return TemplateVariable(name, hint, regex)
        }
    }
}

data class TemplateVariable(
    val name: String,
    val hint: String?,
    val regex: String,
)
