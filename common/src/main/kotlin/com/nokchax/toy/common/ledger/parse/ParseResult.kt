package com.nokchax.toy.common.ledger.parse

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
        /** 은행 출금 알림 (merchant 는 받는 쪽). 출금 기록으로 정한 상대일 때만 결제로 넣는다 */
        val withdrawal: Boolean = false,
        /** 읽은 템플릿 */
        val templateId: Long? = null,
    ) : ParseResult

    /** 결제 알림이 아님 (광고, 청구 안내, 결제가 아닌 형식의 템플릿 등) */
    data class NotPayment(
        val reason: String,
    ) : ParseResult {
        companion object {
            fun nonPaymentTemplate(rule: TemplateRule) = NotPayment("결제가 아닌 형식 (템플릿 #${rule.id} ${rule.name})")

            fun noPaymentWord() = NotPayment("승인 · 결제 문구가 없음")
        }
    }

    /** 템플릿은 맞았는데 금액 · 가맹점을 읽지 못함. 템플릿을 고친 뒤 다시 처리한다 */
    data class Failure(
        val reason: String,
    ) : ParseResult {
        companion object {
            fun noAmount(templateId: Long) = Failure("금액을 찾지 못함 (템플릿 #$templateId)")

            fun unreadableAmount(text: String, templateId: Long) = Failure("금액을 읽지 못함: $text (템플릿 #$templateId)")

            fun noMerchant(templateId: Long) = Failure("가맹점을 찾지 못함 (템플릿 #$templateId)")
        }
    }

    /** 결제 같은데 맞는 템플릿이 없음 (새 형식). 원문은 PENDING 으로 두고 bot 이 템플릿 초안을 만들어 묻는다 */
    data object NoTemplate : ParseResult
}

enum class PaymentKind {
    APPROVAL,
    CANCEL,
    ;

    companion object {
        fun of(text: String?): PaymentKind = if (text?.uppercase() == CANCEL.name) CANCEL else APPROVAL
    }
}
