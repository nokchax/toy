package com.nokchax.toy.internal.api

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.ingest.ReprocessResult
import com.nokchax.toy.common.ledger.item.LedgerItemService
import com.nokchax.toy.common.ledger.item.PaymentItems
import com.nokchax.toy.common.ledger.query.LedgerQueryService
import com.nokchax.toy.common.ledger.query.RawMessageView
import com.nokchax.toy.common.ledger.query.TransactionView
import com.nokchax.toy.common.ledger.question.LedgerQuestionService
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
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime

@RestController
@RequestMapping("/api/ledger")
class LedgerApiController(
    private val queryService: LedgerQueryService,
    private val ingestService: LedgerIngestService,
    private val questionService: LedgerQuestionService,
    private val summaryService: LedgerSummaryService,
    private val itemService: LedgerItemService,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @GetMapping("/raw-messages")
    fun rawMessages(@RequestParam(required = false) status: LedgerParseStatus?): List<RawMessageView> = queryService.rawMessages(chatId, status)

    @GetMapping("/transactions")
    fun transactions(@RequestParam(defaultValue = "30") days: Long): List<TransactionView> = queryService.transactions(chatId, ZonedDateTime.now(clock).minusDays(days))

    @GetMapping("/questions")
    fun questions(@RequestParam(required = false) status: LedgerQuestionStatus?): List<QuestionView> = questionService.questions(chatId, status)

    @GetMapping("/summary")
    fun summary(): Overview = summaryService.overview(chatId, ZonedDateTime.now(clock))

    @GetMapping("/month")
    fun month(@RequestParam(required = false) month: YearMonth?): MonthReport = summaryService.monthReport(chatId, month ?: YearMonth.now(clock), LocalDate.now(clock))

    @PostMapping("/reprocess")
    fun reprocess(): ReprocessResult = ingestService.reprocess(chatId)

    @PatchMapping("/transactions/{id}")
    fun editTransaction(@PathVariable id: Long, @RequestBody request: EditPaymentRequest): PaymentItems = itemService.editPayment(chatId, id, request.merchant, request.paymentMethod)
}

data class EditPaymentRequest(
    val merchant: String? = null,
    val paymentMethod: String? = null,
)
