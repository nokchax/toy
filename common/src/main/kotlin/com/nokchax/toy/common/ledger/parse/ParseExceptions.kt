package com.nokchax.toy.common.ledger.parse

import com.nokchax.toy.common.exception.BotException

class InvalidTemplateException(message: String) : BotException(message) {
    companion object {
        fun empty() = InvalidTemplateException("템플릿이 비었다옹")

        fun tooLong(limit: Int) = InvalidTemplateException("템플릿이 ${limit}자를 넘는다옹")

        fun unclosedBrace(rest: String) = InvalidTemplateException("템플릿의 { 가 닫히지 않았다옹: ${rest.take(20)}")

        fun unmatchedClose() = InvalidTemplateException("템플릿에 짝 없는 } 가 있다옹")

        fun duplicateVariable(name: String) = InvalidTemplateException("템플릿 변수 {$name} 가 두 번 나온다옹")

        fun invalidVariableName(placeholder: String) = InvalidTemplateException("템플릿 변수 이름은 영문 · 숫자다옹: {$placeholder}")

        fun tooManyWildcards(limit: Int) = InvalidTemplateException("{*} 는 ${limit}개까지만 쓴다옹")

        fun missingVariable(name: String) = InvalidTemplateException("결제 템플릿에는 {$name} 가 있어야 한다옹")

        fun invalidMapping(fields: Collection<String>, line: String) = InvalidTemplateException("field_mappings 는 한 줄에 key=value, key 는 ${fields.joinToString()} 중 하나다옹: $line")

        fun duplicate(id: Long, name: String) = InvalidTemplateException("같은 형식의 템플릿이 이미 있다옹 (#$id $name)")
    }
}

class TemplateMismatchException(message: String) : BotException(message) {
    companion object {
        fun notMatched() = TemplateMismatchException("템플릿이 원문과 맞지 않는다옹")

        fun unreadable(reason: String) = TemplateMismatchException(reason)

        fun noPayment() = TemplateMismatchException("결제를 읽지 못했다옹")
    }
}
