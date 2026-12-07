package com.nokchax.toy.common.ledger.template

import com.nokchax.toy.common.domain.ledger.LedgerTemplateProposalStatus
import com.nokchax.toy.common.exception.BotException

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
