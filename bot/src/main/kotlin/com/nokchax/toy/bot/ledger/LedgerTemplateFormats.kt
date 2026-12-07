package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.bot.command.buttons
import com.nokchax.toy.bot.ledger.LedgerFormats.money
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.ledger.parse.PaymentKind
import com.nokchax.toy.common.ledger.template.ApprovedTemplate
import com.nokchax.toy.common.ledger.template.FilterView
import com.nokchax.toy.common.ledger.template.ProposalView
import com.nokchax.toy.common.ledger.template.TemplatePreview
import com.nokchax.toy.common.ledger.template.TemplateView
import java.time.format.DateTimeFormatter

/** 알림 템플릿 · 필터 · 새 형식 초안 메시지 */
object LedgerTemplateFormats {
    private val TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm")
    private const val BODY_LENGTH = 400
    private const val LIST_PATTERN_LENGTH = 80

    /** 새 형식 알림: 초안과 그 초안으로 읽은 결과를 보여 주고 예/아니오를 묻는다 */
    fun proposal(p: ProposalView): String = buildString {
        appendLine("🆕 새 알림 형식이다옹. 이 템플릿을 추가할까옹?")
        appendLine()
        appendLine("📨 원문 #${p.rawMessageId}${p.sender?.let { " ($it)" } ?: ""}")
        appendLine(p.body.orEmpty().ellipsis(BODY_LENGTH))
        appendLine()
        appendLine("🧩 ${p.name ?: "(이름 없음)"} (초안 #${p.id})")
        appendLine(p.pattern.orEmpty())
        p.fieldMappings?.let { appendLine(it.lines().joinToString(" · ")) }
        appendLine()
        append(preview(p.preview))
    }

    fun proposalButtons(p: ProposalView): List<List<Button>> = buttons(
        listOf(Button("✅ 예 (추가)", "/lg tplok ${p.id}"), Button("❌ 아니오 (무시)", "/lg tplno ${p.id}")),
    )

    /** 이 템플릿으로 읽은 결과 */
    fun preview(preview: TemplatePreview?): String = when {
        preview == null -> "👀 읽은 결과 없음"

        !preview.payment -> "👀 결제가 아닌 알림으로 보고 무시한다옹"

        else -> buildString {
            append("👀 이렇게 읽는다옹: ")
            append(
                if (preview.withdrawal) {
                    "출금"
                } else if (preview.kind == PaymentKind.CANCEL) {
                    "결제 취소"
                } else {
                    "결제"
                },
            )
            append(" · ${preview.merchant} ${preview.amount?.money(preview.currency ?: "KRW")}")
            preview.paymentMethod?.let { append(" · $it") }
            preview.paidAt?.let { append(" · ${it.format(TIME)}") }
            preview.installmentMonths?.takeIf { it > 0 }?.let { append(" · ${it}개월") }
        }
    }

    /** 초안을 만들지 못했거나 원문과 맞지 않음 */
    fun failed(p: ProposalView): String = "⚠️ 새 알림 형식인데 템플릿 초안을 만들지 못했다옹 (원문 #${p.rawMessageId} · FAILED)\n" +
        "${p.error.orEmpty()}\n\n${p.body.orEmpty().ellipsis(BODY_LENGTH)}\n\nMCP ledger_add_template 로 넣고 reprocess_ledger 로 다시 처리하면 된다옹"

    fun approved(a: ApprovedTemplate): String = buildString {
        append("✅ 템플릿 #${a.template.id} ${a.template.name} 를 추가했다옹\n")
        append(
            when {
                a.transactionId != null -> "📨 원문 #${a.proposal.rawMessageId} → 결제 #${a.transactionId} 로 넣었다옹"
                a.rawStatus == LedgerParseStatus.PARSED -> "📨 원문 #${a.proposal.rawMessageId} → 처리했다옹 (취소 등)"
                else -> "📨 원문 #${a.proposal.rawMessageId} → ${a.rawStatus}${a.rawError?.let { " ($it)" } ?: ""}"
            },
        )
        if (a.otherProcessed > 0) append("\n같은 형식을 기다리던 원문 ${a.otherProcessed}건도 처리했다옹")
    }

    fun rejected(p: ProposalView): String = "❌ 초안 #${p.id} 를 거절했다옹. 원문 #${p.rawMessageId} 는 결제가 아닌 것(IGNORED)으로 남긴다옹"

    fun list(templates: List<TemplateView>, filters: List<FilterView>, open: List<ProposalView>): String = buildString {
        append("🧩 알림 템플릿 ${templates.size}개 (위에서부터 맞춰 본다옹)")
        templates.forEach {
            append("\n#${it.id} ${it.name}${if (it.isPayment) "" else " (결제 아님)"}\n   ${it.pattern.replace('\n', ' ').ellipsis(LIST_PATTERN_LENGTH)}")
        }
        append("\n\n").append(filters(filters))
        if (open.isNotEmpty()) {
            append("\n\n🆕 답을 기다리는 초안")
            open.forEach { append("\n#${it.id} ${it.name ?: "-"} (원문 #${it.rawMessageId}) → /lg tplok ${it.id} · /lg tplno ${it.id}") }
        }
    }

    /** 필터 목록 (모두 통과해야 템플릿을 맞춰 본다) */
    fun filters(filters: List<FilterView>): String = buildString {
        append("🚦 필터").append(if (filters.isEmpty()) " 없음" else " (모두 통과해야 템플릿을 맞춰 본다옹)")
        filters.forEach { append("\n${it.type}: ${it.values.joinToString(", ")}") }
    }

    fun filter(type: String, filter: FilterView?): String = filter?.let { "🚦 $type 필터: ${it.values.joinToString(", ")}" } ?: "🚦 $type 필터를 지웠다옹"
}
