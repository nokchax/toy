package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles

@SpringBootTest
@ActiveProfiles("test")
class LedgerQuestionToolsTest(
    @Autowired private val tools: LedgerQuestionTools,
    @Autowired private val questionRepository: LedgerQuestionRepository,
    @Autowired private val ledger: LedgerToolsFixture,
) {
    @BeforeEach
    @AfterEach
    fun reset() = ledger.reset()

    @Test
    fun `질문에 답을 단다`() {
        val question = ledger.question(ledger.payment())

        assertThat(tools.answerQuestion(question.id, "볼펜 두 자루").status).isEqualTo(LedgerQuestionStatus.ANSWERED)
        assertThat(questionRepository.findById(question.id).orElseThrow().answerText).isEqualTo("볼펜 두 자루")
    }

    @Test
    fun `질문이 없던 결제도 다시 물을 수 있다`() {
        val saved = ledger.payment()

        assertThat(tools.reask(saved.id).status).isEqualTo(LedgerQuestionStatus.WAITING)
        assertThat(questionRepository.findByTransactionId(saved.id)).isNotNull()
    }

    @Test
    fun `다시 물은 질문은 건너뛸 수 있다`() {
        val question = tools.reask(ledger.payment().id)

        assertThat(tools.skipQuestion(question.id).status).isEqualTo(LedgerQuestionStatus.SKIPPED)
    }
}
