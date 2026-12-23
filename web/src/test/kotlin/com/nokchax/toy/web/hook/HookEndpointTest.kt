package com.nokchax.toy.web.hook

import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.ledger.LedgerCleaner
import com.nokchax.toy.common.ledger.ingest.InvalidNotificationException
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.ActiveProfiles

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class HookEndpointTest(
    @Autowired private val rawMessageRepository: LedgerRawMessageRepository,
    @Autowired private val ingestService: LedgerIngestService,
    @Autowired private val ledgerCleaner: LedgerCleaner,
    @LocalServerPort port: Int,
) {
    private val hook = HookClient(port)

    @BeforeEach
    fun setUp() = ledgerCleaner.clear()

    @Test
    fun `키가 없거나 틀리면 401 이고 저장하지 않는다`() {
        assertThat(hook.post(CARD_SMS, key = null).statusCode()).isEqualTo(401)
        assertThat(hook.post(CARD_SMS, key = "wrong").statusCode()).isEqualTo(401)
        assertThat(rawMessageRepository.count()).isZero()
    }

    @Test
    fun `알림 원문을 그대로 저장한다 (charset 이 없어도 UTF-8 한글)`() {
        val response = hook.post(CARD_SMS)

        assertThat(response.statusCode()).isEqualTo(200)
        assertThat(response.body()).contains("saved")
        val saved = rawMessageRepository.findAllByChatIdOrderByIdDesc(100L).single()
        assertThat(saved.body).isEqualTo(CARD_SMS)
        assertThat(saved.sender).isEqualTo("com.shcard.smartpay")
        assertThat(saved.parseStatus).isEqualTo(LedgerParseStatus.PARSED)
    }

    @Test
    fun `빈 본문은 저장하지 않고, 너무 긴 본문은 413`() {
        assertThat(hook.post("   ").body()).contains("empty")
        assertThat(hook.post("가".repeat(4001)).statusCode()).isEqualTo(413)
        assertThat(rawMessageRepository.count()).isZero()
    }

    @Test
    fun `길이는 저장할 때와 같은 기준(보이지 않는 글자 · 앞뒤 공백 뺀 글자 수)으로 잰다`() {
        assertThat(hook.post("가".repeat(4000) + "\u200B".repeat(10) + "  ").body()).contains("saved")
        assertThat(rawMessageRepository.findAll().single().body).hasSize(4000)
        assertThatThrownBy { ingestService.ingestNotification(100L, "app", "나".repeat(4001)) }
            .isInstanceOf(InvalidNotificationException::class.java)
            .hasMessage("알림이 4000자를 넘는다옹")
    }

    @Test
    fun `hook 은 로그인 페이지로 보내지 않고, 다른 페이지는 여전히 로그인이 필요하다`() {
        assertThat(hook.post(CARD_SMS).statusCode()).isEqualTo(200)
        assertThat(hook.get("/").statusCode()).isEqualTo(302)
    }
}
