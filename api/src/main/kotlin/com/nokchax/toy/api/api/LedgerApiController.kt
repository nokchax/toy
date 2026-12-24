package com.nokchax.toy.api.api

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.function.daysAgo
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.function.thisMonth
import com.nokchax.toy.common.function.today
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.ingest.ReprocessResult
import com.nokchax.toy.common.ledger.item.LedgerPaymentService
import com.nokchax.toy.common.ledger.item.PaymentItems
import com.nokchax.toy.common.ledger.query.LedgerQueryService
import com.nokchax.toy.common.ledger.query.RawMessageView
import com.nokchax.toy.common.ledger.query.TransactionView
import com.nokchax.toy.common.ledger.question.LedgerQuestionQueryService
import com.nokchax.toy.common.ledger.question.QuestionView
import com.nokchax.toy.common.ledger.summary.LedgerSummaryService
import com.nokchax.toy.common.ledger.summary.MonthReport
import com.nokchax.toy.common.ledger.summary.Overview
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.YearMonth

@RestController
@RequestMapping("/api/ledger")
class LedgerApiController(
    private val queryService: LedgerQueryService,
    private val ingestService: LedgerIngestService,
    private val questionQueryService: LedgerQuestionQueryService,
    private val summaryService: LedgerSummaryService,
    private val paymentService: LedgerPaymentService,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @GetMapping("/raw-messages")
    fun rawMessages(@RequestParam(required = false) status: LedgerParseStatus?): List<RawMessageView> = queryService.rawMessages(chatId, status)

    @GetMapping("/transactions")
    fun transactions(@RequestParam(defaultValue = "30") days: Long): List<TransactionView> = queryService.transactions(chatId, clock.daysAgo(days))

    @GetMapping("/questions")
    fun questions(@RequestParam(required = false) status: LedgerQuestionStatus?): List<QuestionView> = questionQueryService.questions(chatId, status)

    @GetMapping("/summary")
    fun summary(): Overview = summaryService.overview(chatId, clock.now())

    @GetMapping("/month")
    fun month(@RequestParam(required = false) month: YearMonth?): MonthReport = summaryService.monthReport(chatId, month ?: clock.thisMonth(), clock.today())

    @PostMapping("/reprocess")
    fun reprocess(): ReprocessResult = ingestService.reprocess(chatId)

    @PatchMapping("/transactions/{id}")
    fun editTransaction(@PathVariable id: Long, @RequestBody request: EditPaymentRequest): PaymentItems = paymentService.editPayment(chatId, id, request.merchant, request.paymentMethod)
}

data class EditPaymentRequest(
    val merchant: String? = null,
    val paymentMethod: String? = null,
)
