package com.nokchax.toy.internal.api

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.exception.BotException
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
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.YearMonth
import java.time.ZonedDateTime

/** 가계부 조회 · 다시 처리. 모두 toy.owner-chat-id 소유로 다룬다 */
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

    /** 최근 원문 100개. status: PENDING | PARSED | IGNORED | FAILED */
    @GetMapping("/raw-messages")
    fun rawMessages(@RequestParam(required = false) status: LedgerParseStatus?): List<RawMessageView> = queryService.rawMessages(chatId, status)

    /** 최근 며칠 결제 (기본 30일, 최대 500개) */
    @GetMapping("/transactions")
    fun transactions(@RequestParam(defaultValue = "30") days: Long): List<TransactionView> = queryService.transactions(chatId, ZonedDateTime.now(clock).minusDays(days))

    /** 최근 질문과 답 100개. status: WAITING | ASKED | ANSWERED | SKIPPED | CANCELED */
    @GetMapping("/questions")
    fun questions(@RequestParam(required = false) status: LedgerQuestionStatus?): List<QuestionView> = questionService.questions(chatId, status)

    /** 오늘 · 이번 주 · 이번 달 합계, 지난달 같은 기간, 이번 달 분류별 */
    @GetMapping("/summary")
    fun summary(): Overview = summaryService.overview(chatId, ZonedDateTime.now(clock))

    /** 한 달 결산. month: 2026-11 (없으면 이번 달) */
    @GetMapping("/month")
    fun month(@RequestParam(required = false) month: YearMonth?): MonthReport = summaryService.monthReport(chatId, month ?: YearMonth.now(clock))

    /** 결제로 만들지 못한 원문(PENDING · FAILED · IGNORED)을 다시 처리한다. 파서를 고쳐 배포한 뒤 부른다 */
    @PostMapping("/reprocess")
    fun reprocess(): ReprocessResult = ingestService.reprocess(chatId)

    /** 결제의 가게 · 결제수단 고치기. 넘긴 것만 바꾸고, paymentMethod 를 "" 로 주면 지운다 */
    @PatchMapping("/transactions/{id}")
    fun editTransaction(@PathVariable id: Long, @RequestBody request: EditPaymentRequest): PaymentItems = itemService.editPayment(chatId, id, request.merchant, request.paymentMethod)

    /** 없는 결제 · 잘못된 값 등 사용자 오류 */
    @ExceptionHandler(BotException::class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun badRequest(e: BotException): Map<String, String?> = mapOf("error" to e.message)
}

/** PATCH /api/ledger/transactions/{id} 본문. 둘 다 없으면 400 */
data class EditPaymentRequest(
    val merchant: String? = null,
    val paymentMethod: String? = null,
)
