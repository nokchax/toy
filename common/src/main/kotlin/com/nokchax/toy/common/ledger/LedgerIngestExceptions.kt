package com.nokchax.toy.common.ledger

import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerTemplateProposalStatus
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

class InvalidNotificationException(message: String) : BotException(message) {
    companion object {
        fun receivedAt(text: String) = InvalidNotificationException("받은 시각은 yyyy-MM-dd HH:mm 또는 MM-dd HH:mm 이다옹: $text")

        fun tooLong(limit: Int) = InvalidNotificationException("알림이 ${limit}자를 넘는다옹")

        fun empty() = InvalidNotificationException("알림 내용이 비었다옹")

        fun duplicate() = InvalidNotificationException("같은 앱의 같은 알림이 이미 있다옹")

        fun notDismissed(rawMessageId: Long, status: LedgerParseStatus) = InvalidNotificationException("지운 결제가 아니다옹 (원문 #$rawMessageId: $status)")
    }
}

class InvalidFilterException(message: String) : BotException(message) {
    companion object {
        fun tooManyValues() = InvalidFilterException("필터 값이 너무 많다옹")
    }
}

class ProposalStateException(message: String) : BotException(message) {
    companion object {
        fun alreadyAnswered(proposalId: Long, status: LedgerTemplateProposalStatus) = ProposalStateException("이미 답한 템플릿 초안이다옹 (#$proposalId: ${status.label})")

        fun empty(proposalId: Long) = ProposalStateException("내용이 없는 초안이다옹: #$proposalId")
    }
}

class LedgerNotFoundException(message: String) : BotException(message) {
    companion object {
        fun rawMessage(id: Long) = LedgerNotFoundException("없는 원문이다옹: #$id")

        fun template(id: Long) = LedgerNotFoundException("없는 템플릿이다옹: #$id")

        fun proposal(id: Long) = LedgerNotFoundException("없는 템플릿 초안이다옹: #$id")
    }
}
