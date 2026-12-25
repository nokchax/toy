package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.reply
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.ledger.LedgerCategoryRepository
import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawSource
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.ledger.LedgerCleaner
import com.nokchax.toy.common.ledger.category.resetTestCategories
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.math.BigDecimal
import java.time.ZoneId
import java.time.ZonedDateTime

@SpringBootTest
@ActiveProfiles("test")
class LedgerCommandTest(
    @Autowired private val dispatcher: CommandDispatcher,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val merchantRepository: LedgerMerchantRepository,
    @Autowired private val rawMessageRepository: LedgerRawMessageRepository,
    @Autowired private val categoryRepository: LedgerCategoryRepository,
    @Autowired private val ledgerCleaner: LedgerCleaner,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    private val chatId = 100L

    @BeforeEach
    fun setUp() {
        ledgerCleaner.clear()
        categoryRepository.resetTestCategories(chatId)
    }

    private fun send(text: String) = dispatcher.reply(chatId, text)

    private fun payment(): Long {
        val merchant = merchantRepository.save(LedgerMerchant(chatId, "김밥천국", "김밥천국"))
        return transactionRepository.save(LedgerTransaction(chatId, null, merchant.id, LedgerTransactionSource.MANUAL, ZonedDateTime.now(), BigDecimal("9000"), "KRW", null, 0)).id
    }

    @Test
    fun `취소로 표시하고 되돌리고, 다시 물으면 질문 목록에 나온다`() {
        val id = payment()

        val canceled = send("/lg cancel $id")
        assertThat(canceled.text).contains("김밥천국", "취소로 표시했다옹")
        assertThat(canceled.buttons.flatten().map { it.callback }).containsExactly("/lg uncancel $id")
        assertThat(transactionRepository.findById(id).orElseThrow().canceledAt).isNotNull()

        assertThat(send("/lg uncancel $id").text).contains("취소를 되돌렸다옹")
        assertThat(transactionRepository.findById(id).orElseThrow().canceledAt).isNull()

        assertThat(send("/lg reask $id").text).contains("김밥천국 9,000원 다시 묻는다옹")
        assertThat(send("/lg q").text).contains("❓ 질문 최근 1건", "김밥천국 9,000원 · WAITING")
        assertThat(send("/lg q answered").text).contains("(ANSWERED) 최근 0건", "없다옹")
        assertThat(send("/lg q 모름").text).startsWith("/ledger q [")
    }

    @Test
    fun `결제의 가게 · 결제수단을 고치고, 결제수단 - 는 지운다`() {
        val id = payment()

        val shop = send("/lg edit $id 가게 풍덕천 주유소")
        assertThat(shop.text).contains("풍덕천 주유소 9,000원", "✏️ 가게를 고쳤다옹: 풍덕천 주유소")
        assertThat(send("/lg edit $id 수단 현금").text).contains("✏️ 결제수단을 고쳤다옹: 현금")
        assertThat(transactionRepository.findById(id).orElseThrow().paymentMethod).isEqualTo("현금")
        assertThat(send("/lg e $id pay -").text).contains("결제수단을 지웠다옹")
        assertThat(transactionRepository.findById(id).orElseThrow().paymentMethod).isNull()
        assertThat(send("/lg edit $id 메모 세차").text).startsWith("/ledger edit <결제 id>")
        assertThat(send("/lg edit $id 가게").text).startsWith("/ledger edit <결제 id>")
    }

    @Test
    fun `알림 원문은 상태로 거르고 본문을 한 줄로 보여 준다`() {
        rawMessageRepository.save(LedgerRawMessage(chatId, LedgerRawSource.NOTIFICATION, "신한카드", "신한카드 승인\n12,000원 스타벅스", "hash-1", ZonedDateTime.now()))

        assertThat(send("/lg raw").text).contains("📨 알림 원문 최근 1건", "신한카드 · PENDING", "신한카드 승인 12,000원 스타벅스")
        assertThat(send("/lg raw failed").text).contains("(FAILED) 최근 0건")
    }

    @Test
    fun `폰이 못 보낸 알림을 받은 시각 · 앱과 함께 넣고, 결제가 아니면 원문만 남는다`() {
        val added = send("/lg rawadd -at \"12-03 06:00\" -app SOL 출금 50,000원 110123456789 입출금(1234) 12.03 06:00")

        assertThat(added.text).contains("📨 원문을 넣었다옹", "12-03 06:00 SOL · IGNORED", "출금 50,000원")
        val raw = rawMessageRepository.findAll().single()
        assertThat(raw.sender).isEqualTo("SOL")
        // DB 에서 읽으면 JVM 시간대 (CI 는 UTC)
        val receivedAt = raw.receivedAt.withZoneSameInstant(ZoneId.of("Asia/Seoul"))
        assertThat(receivedAt.monthValue to receivedAt.hour).isEqualTo(12 to 6)
        assertThat(transactionRepository.count()).isZero()

        assertThat(send("/lg rawadd -at \"12-03 06:05\" -app SOL 출금 50,000원 110123456789 입출금(1234) 12.03 06:00").text).contains("같은 앱의 같은 알림을 10분 안에 이미 받았다옹")
        assertThat(send("/lg rawadd -at 어제 출금 1,000원").text).contains("받은 시각은")
        assertThat(send("/lg rawadd").text).startsWith("/ledger rawadd")
    }

    @Test
    fun `출금을 결제로 넣을 상대를 정하고 보고 뺀다`() {
        assertThat(send("/lg wd").text).contains("출금을 결제로 넣는 상대가 없다옹")

        assertThat(send("/lg wd add 홍길동 주거/통신 > 월세 -name 월세").text).contains("홍길동 로 나가는 돈을 월세 (주거/통신 > 월세) 로 넣는다옹")
        assertThat(send("/lg wd").text).contains("· 홍길동 → 월세 (주거/통신 > 월세)")
        assertThat(send("/lg wd add 김철수 없는분류").text).doesNotContain("넣는다옹")

        assertThat(send("/lg wd rm 홍길동").text).contains("이제 결제로 넣지 않는다옹")
        assertThat(send("/lg wd rm 홍길동").text).contains("출금을 기록하는 상대가 아니다옹")
        assertThat(send("/lg wd 모름").text).startsWith("/ledger wd")
    }

    @Test
    fun `태그는 기간으로 붙이고, 보고서 · 목록 · 결제 목록에 보이고, 떼고 지워도 결제는 남는다`() {
        val id = payment()

        assertThat(send("/lg tag 공주여행 오늘").text).contains("🔖 공주여행", "이미 있던 결제 1건에 붙였고")
        assertThat(send("/lg tag 공주여행").text).contains("합계 9,000원 (1건)", "#$id", "김밥천국 9,000원")
        assertThat(send("/lg list").text).contains("김밥천국 9,000원 🔖공주여행")
        assertThat(send("/lg tag").text).contains("🔖 태그 1개", "공주여행 (", "9,000원 (1건)")
        assertThat(send("/lg tag rm $id 공주여행").text).contains("뗐다옹", "붙은 결제 0건")
        assertThat(send("/lg tag add $id #공주여행").text).contains("붙였다옹", "붙은 결제 1건")
        assertThat(send("/lg tag del 공주여행").text).contains("결제 1건은 그대로")
        assertThat(transactionRepository.findAll()).hasSize(1)
        assertThat(send("/lg tag 공주여행").text).contains("없는 태그")
        assertThat(send("/lg tag 공주여행 어느날").text).startsWith("/ledger tag <태그> <기간>")
    }

    @Test
    fun `직접 기록은 키가 없으면 이유를 말한다`() {
        assertThat(send("/lg add 점심 김치찌개 9000원").text).contains("Anthropic API 키가 필요하다옹")
        assertThat(send("/lg add").text).startsWith("/ledger add <글>")
    }

    @Test
    fun `틀린 인자에는 그 명령의 사용법을 말한다`() {
        val id = payment()
        val usages = listOf(
            "/lg cat 모름" to "/ledger cat add <대분류> [소분류]\n/ledger cat del <대분류> [소분류]",
            "/lg cat add" to "/ledger cat add <대분류> [소분류]\n/ledger cat del <대분류> [소분류]",
            "/lg month 어제" to "/ledger month [last|2026-11|11]",
            "/lg list abc" to "/ledger list [일수]",
            "/lg list -5" to "/ledger list [일수]",
            "/lg pick 1 둘" to "/ledger pick <질문 id> <번호>",
            "/lg skip" to "/ledger skip <질문 id>",
            "/lg never" to "/ledger never <질문 id>",
            "/lg recat $id 하나" to "/ledger recat <결제 id> [대분류 번호]",
            "/lg setcat $id" to "/ledger setcat <결제 id> <번호>",
            "/lg items" to "/ledger items <결제 id>",
            "/lg del 모름" to "/ledger del <결제 id>",
            "/lg delok" to "/ledger delok <결제 id>",
            "/lg undel" to "/ledger undel <원문 id>",
            "/lg cancel" to "/ledger cancel <결제 id>",
            "/lg uncancel" to "/ledger uncancel <결제 id>",
            "/lg reask" to "/ledger reask <결제 id>",
            "/lg raw 모름" to "/ledger raw [FAILED|IGNORED|PARSED|PENDING|DISMISSED]",
            "/lg tag add $id" to "/ledger tag add <결제 id> <태그>\n/ledger tag rm <결제 id> <태그>",
            "/lg tag rm" to "/ledger tag add <결제 id> <태그>\n/ledger tag rm <결제 id> <태그>",
            "/lg tag del" to "/ledger tag del <태그>",
            "/lg tpl 모름" to "/ledger tpl [del <템플릿 id>]",
            "/lg tplok" to "/ledger tplok <초안 id>",
            "/lg tplno" to "/ledger tplno <초안 id>",
            "/lg agentok" to "/ledger agentok <확인 id>",
            "/lg agentno" to "/ledger agentno <확인 id>",
        )

        assertThat(usages.map { (command, _) -> command to send(command).text }).isEqualTo(usages)
    }

    @Test
    fun `이미 붙은 태그를 다시 붙이면 그렇다고 말한다`() {
        val id = payment()
        send("/lg tag 공주여행 오늘")

        assertThat(send("/lg tag add $id 공주여행").text).contains("이미 붙어 있다옹")
    }

    @Test
    fun `하위 명령이 없으면 합계와 답할 결제를, sum · month 는 요약과 결산을 보인다`() {
        payment()

        assertThat(send("/lg").text).startsWith("📊 오늘 9,000원").contains("답을 기다리는 질문이 없다옹")
        assertThat(send("/lg 모르는거").text).startsWith("📊 오늘 9,000원")
        assertThat(send("/lg s").text).startsWith("📊 가계부 요약\n오늘 9,000원 (1건)")
        assertThat(send("/lg m").text).contains("결산\n합계 9,000원 (1건)")
    }

    @Test
    fun `결제 목록은 일수가 없으면 이번 달, 일수를 주면 최근 며칠이다`() {
        assertThat(send("/lg list").text).matches("🧾 \\d{1,2}월 결제가 없다옹")

        payment()

        assertThat(send("/lg list").text).containsPattern("^🧾 \\d{1,2}월 결제 1건 · 합계 9,000원")
        assertThat(send("/lg ls 0").text).startsWith("🧾 최근 0일 결제 1건 · 합계 9,000원")
    }
}
