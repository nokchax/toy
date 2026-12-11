package com.nokchax.toy.common.ledger.parse

import com.nokchax.toy.common.domain.ledger.Category
import java.math.BigDecimal
import java.time.ZonedDateTime

sealed interface ParseResult {
    data class Payment(
        val kind: PaymentKind,
        val amount: BigDecimal,
        val currency: String,
        val paidAt: ZonedDateTime,
        val merchant: String,
        val paymentMethod: String?,
        val installmentMonths: Int,
        val withdrawal: Boolean = false,
        val templateId: Long? = null,
        val cumulative: BigDecimal? = null,
        val category: Category? = null,
    ) : ParseResult {
        val refund: Boolean get() = kind == PaymentKind.REFUND

        val recordedAmount: BigDecimal get() = if (refund) amount.negate() else amount
    }

    data class NotPayment(
        val reason: String,
    ) : ParseResult {
        companion object {
            fun nonPaymentTemplate(rule: TemplateRule) = NotPayment("결제가 아닌 형식 (템플릿 #${rule.id} ${rule.name})")

            fun noPaymentWord() = NotPayment("승인 · 결제 문구가 없음")
        }
    }

    data class Failure(
        val reason: String,
    ) : ParseResult {
        companion object {
            fun noAmount(templateId: Long) = Failure("금액을 찾지 못함 (템플릿 #$templateId)")

            fun unreadableAmount(text: String, templateId: Long) = Failure("금액을 읽지 못함: $text (템플릿 #$templateId)")

            fun noMerchant(templateId: Long) = Failure("가맹점을 찾지 못함 (템플릿 #$templateId)")
        }
    }

    data object NoTemplate : ParseResult
}

enum class PaymentKind {
    APPROVAL,
    CANCEL,
    REFUND,
    ;

    companion object {
        fun of(text: String?): PaymentKind = entries.firstOrNull { it.name == text?.uppercase() } ?: APPROVAL
    }
}
