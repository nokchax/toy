package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterRepository
import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterType
import com.nokchax.toy.common.domain.ledger.LedgerNotificationTemplateRepository
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerTemplateProposalRepository
import com.nokchax.toy.common.domain.ledger.LedgerTemplateProposalStatus
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.template.LedgerFilterService
import com.nokchax.toy.common.ledger.template.LedgerTemplateService
import com.nokchax.toy.common.ledger.template.TemplateDraft
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.never
import org.mockito.Mockito.reset
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean

/** 맞는 템플릿이 없는 알림 → Claude 초안 → 사람에게 예/아니오 → 템플릿 저장 · 다시 처리 / IGNORED */
@SpringBootTest
@ActiveProfiles("test")
class LedgerTemplateFlowTest(
    @Autowired private val ingestService: LedgerIngestService,
    @Autowired private val templateService: LedgerTemplateService,
    @Autowired private val filterService: LedgerFilterService,
    @Autowired private val draftJob: LedgerTemplateDraftJob,
    @Autowired private val dispatcher: CommandDispatcher,
    @Autowired private val templateRepository: LedgerNotificationTemplateRepository,
    @Autowired private val filterRepository: LedgerNotificationFilterRepository,
    @Autowired private val proposalRepository: LedgerTemplateProposalRepository,
    @Autowired private val rawMessageRepository: LedgerRawMessageRepository,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val merchantRepository: LedgerMerchantRepository,
    @Autowired private val questionRepository: LedgerQuestionRepository,
    @Autowired private val itemRepository: LedgerItemRepository,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    @MockitoBean
    private lateinit var interpreter: AnswerInterpreter

    private val chatId = 100L
    private var nextMessageId = 700

    /** 보낸 메시지 (글, 버튼) */
    private val sent = mutableListOf<Pair<String, List<List<Button>>>>()
    private lateinit var seededTemplates: Set<Long>
    private lateinit var seededFilters: Map<LedgerNotificationFilterType, List<String>>

    private val kakaoPay = "카카오페이\n결제 완료\n4,500원 · 메가커피 역삼점"
    private val kakaoDraft = TemplateDraft("카카오페이 결제 완료", "카카오페이 결제 완료 {amount}원 · {merchant}", mapOf("paymentMethod" to "카카오페이"), isPayment = true)

    @BeforeEach
    fun setUp() {
        seededTemplates = templateRepository.findAll().map { it.id }.toSet()
        seededFilters = filterRepository.findAll().associate { it.type to it.values }
        clean()
        reset(sender, interpreter)
        `when`(sender.enabled).thenReturn(true)
        `when`(interpreter.enabled).thenReturn(true)
        sent.clear()
        doAnswer {
            sent += it.getArgument<String>(1) to it.getArgument<List<List<Button>>>(2)
            nextMessageId++
        }.`when`(sender).send(anyLong(), anyString(), anyList(), anyBoolean())
    }

    /** 시드 템플릿 · 필터는 남기고 테스트가 넣은 것만 지운다 */
    @AfterEach
    fun tearDown() {
        clean()
        templateRepository.findAll().filter { it.id !in seededTemplates }.forEach { templateRepository.delete(it) }
        LedgerNotificationFilterType.entries.forEach { filterService.setFilter(it, seededFilters[it] ?: emptyList()) }
    }

    private fun clean() {
        itemRepository.deleteAll()
        questionRepository.deleteAll()
        transactionRepository.deleteAll()
        merchantRepository.deleteAll()
        proposalRepository.deleteAll()
        rawMessageRepository.deleteAll()
    }

    private fun send(text: String) = dispatcher.dispatch(BotRequest.parse(text, chatId)!!) as TextResponse

    private fun ingest(body: String, app: String = "com.kakao.talk") = ingestService.ingestNotification(chatId, app, body)

    private fun raw(body: String) = rawMessageRepository.findAll().single { it.body == body }

    @Test
    fun `새 형식은 PENDING 으로 두고 초안을 물어서, 예를 누르면 템플릿을 저장하고 결제로 넣는다`() {
        ingest(kakaoPay)
        assertThat(raw(kakaoPay).parseStatus).isEqualTo(LedgerParseStatus.PENDING)
        assertThat(transactionRepository.count()).isZero()

        `when`(interpreter.draftTemplate(eq(kakaoPay) ?: "", eq("com.kakao.talk"))).thenReturn(kakaoDraft)
        assertThat(draftJob.draftPending()).isEqualTo(1)
        assertThat(draftJob.askDrafted()).isEqualTo(1)

        val (text, buttons) = sent.single()
        assertThat(text).contains("새 알림 형식이다옹", "카카오페이 결제 완료 {amount}원 · {merchant}", "paymentMethod=카카오페이", "결제 · 메가커피 역삼점 4,500원 · 카카오페이")
        val proposal = proposalRepository.findAll().single()
        assertThat(proposal.status).isEqualTo(LedgerTemplateProposalStatus.ASKED)
        assertThat(buttons.flatten().map { it.callback }).containsExactly("/lg tplok ${proposal.id}", "/lg tplno ${proposal.id}")
        // 묻는 동안은 다시 초안을 만들지 않는다
        assertThat(draftJob.draftPending()).isZero()

        // 같은 형식이 또 오면 기다린다
        val second = "카카오페이\n결제 완료\n12,000원 · 교보문고"
        ingest(second)
        assertThat(raw(second).parseStatus).isEqualTo(LedgerParseStatus.PENDING)

        val approved = send("/lg tplok ${proposal.id}")
        assertThat(approved.text).contains("템플릿 #", "카카오페이 결제 완료 를 추가했다옹", "결제 #", "같은 형식을 기다리던 원문 1건도 처리했다옹")
        assertThat(raw(kakaoPay).parseStatus).isEqualTo(LedgerParseStatus.PARSED)
        assertThat(raw(second).parseStatus).isEqualTo(LedgerParseStatus.PARSED)
        assertThat(transactionRepository.findAll().map { it.amount.toInt() to it.paymentMethod }).containsExactlyInAnyOrder(4500 to "카카오페이", 12000 to "카카오페이")
        assertThat(proposalRepository.findAll().single().status).isEqualTo(LedgerTemplateProposalStatus.APPROVED)
        // 두 번째 원문은 초안을 만들기 전에 처리됐으므로 초안이 없다
        assertThat(proposalRepository.count()).isEqualTo(1)

        // 이제 같은 형식은 Claude 없이 바로 결제가 된다
        ingest("카카오페이\n결제 완료\n3,000원 · GS25")
        assertThat(transactionRepository.count()).isEqualTo(3)
        assertThat(draftJob.draftPending()).isZero()
        verify(interpreter, times(1)).draftTemplate(anyString(), anyString())

        assertThat(send("/lg tplok ${proposal.id}").text).contains("이미 답한 템플릿 초안이다옹")
    }

    @Test
    fun `아니오를 누르면 원문은 IGNORED 이고, 다시 처리해도 다시 묻지 않는다`() {
        val notice = "카카오톡 결제 안내\n이번 주 결제 혜택을 확인하세요"
        ingest(notice)
        `when`(interpreter.draftTemplate(anyString(), anyString())).thenReturn(TemplateDraft("결제 혜택 안내", "{*}결제 혜택{*}", emptyMap(), isPayment = false))
        draftJob.draftPending()
        draftJob.askDrafted()
        val proposal = proposalRepository.findAll().single()
        assertThat(proposal.isPayment).isFalse()

        assertThat(send("/lg tplno ${proposal.id}").text).contains("거절했다옹", "IGNORED")
        assertThat(raw(notice).parseStatus).isEqualTo(LedgerParseStatus.IGNORED)

        ingestService.reprocess(chatId)
        assertThat(raw(notice).parseStatus).isEqualTo(LedgerParseStatus.IGNORED)
        assertThat(raw(notice).parseError).contains("거절함")
        assertThat(draftJob.draftPending()).isZero()
        assertThat(templateRepository.count()).isEqualTo(seededTemplates.size.toLong())
    }

    @Test
    fun `초안이 원문과 맞지 않으면 묻지 않고 원문을 FAILED 로 두고 알린다`() {
        ingest(kakaoPay)
        `when`(interpreter.draftTemplate(anyString(), anyString())).thenReturn(TemplateDraft("틀린 초안", "카카오페이 승인 {amount}원 {merchant}", emptyMap(), isPayment = true))

        assertThat(draftJob.draftPending()).isEqualTo(1)
        assertThat(draftJob.askDrafted()).isZero()

        assertThat(raw(kakaoPay).parseStatus).isEqualTo(LedgerParseStatus.FAILED)
        assertThat(proposalRepository.findAll().single().status).isEqualTo(LedgerTemplateProposalStatus.FAILED)
        assertThat(sent.single().first).contains("템플릿 초안을 만들지 못했다옹", "템플릿이 원문과 맞지 않는다옹")

        // 다시 처리하면 초안을 새로 만든다
        ingestService.reprocess(chatId)
        assertThat(raw(kakaoPay).parseStatus).isEqualTo(LedgerParseStatus.PENDING)
        `when`(interpreter.draftTemplate(anyString(), anyString())).thenReturn(kakaoDraft)
        assertThat(draftJob.draftPending()).isEqualTo(1)
        assertThat(proposalRepository.findAll().single().status).isEqualTo(LedgerTemplateProposalStatus.DRAFTED)
    }

    @Test
    fun `요청 한도 · 설정 오류면 원문을 그대로 두고 다음에 다시, API 키가 없으면 부르지 않는다`() {
        ingest(kakaoPay)
        `when`(interpreter.draftTemplate(anyString(), anyString())).thenThrow(InterpretException("요청 한도 초과", retryable = true))

        assertThat(draftJob.draftPending()).isZero()
        assertThat(raw(kakaoPay).parseStatus).isEqualTo(LedgerParseStatus.PENDING)
        assertThat(proposalRepository.count()).isZero()

        reset(interpreter)
        `when`(interpreter.enabled).thenReturn(false)
        assertThat(draftJob.draftPending()).isZero()
        verify(interpreter, never()).draftTemplate(anyString(), anyString())
    }

    @Test
    fun `템플릿 목록 · 지우기와 보낸 앱 필터 명령`() {
        assertThat(send("/lg tpl").text).contains("🧩 알림 템플릿 ${seededTemplates.size}개", "하나카드 체크승인 문자", "SENDER_EXCLUDE: com.Slack")

        val added = templateService.addTemplate("카카오페이", "카카오페이 결제 완료 {amount}원 · {merchant}", null, true, kakaoPay)
        assertThat(send("/lg tpl del ${added.id}").text).contains("템플릿 #${added.id} 카카오페이 를 지웠다옹")

        assertThat(send("/lg filter sender com.kakao.talk, com.samsung.android.spay").text).contains("SENDER 필터: com.kakao.talk, com.samsung.android.spay")
        ingest(kakaoPay, app = "com.other")
        assertThat(raw(kakaoPay).parseStatus).isEqualTo(LedgerParseStatus.IGNORED)
        assertThat(raw(kakaoPay).parseError).isEqualTo("받는 앱이 아님 (com.other)")
        assertThat(send("/lg filter sender").text).contains("SENDER 필터를 지웠다옹")
        assertThat(send("/lg filter").text).contains("SENDER_EXCLUDE").doesNotContain("SENDER: ")
    }
}
