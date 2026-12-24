package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawSource
import com.nokchax.toy.common.domain.ledger.LedgerTemplateProposal
import com.nokchax.toy.common.domain.ledger.LedgerTemplateProposalRepository
import com.nokchax.toy.common.domain.ledger.LedgerTemplateProposalStatus
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.function.sha256
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import java.time.Clock

@SpringBootTest
@ActiveProfiles("test")
class LedgerTemplateToolsTest(
    @Autowired private val tools: LedgerTemplateTools,
    @Autowired private val proposalRepository: LedgerTemplateProposalRepository,
    @Autowired private val rawMessageRepository: LedgerRawMessageRepository,
    @Autowired private val clock: Clock,
    @Autowired private val ledger: LedgerToolsFixture,
) {
    @BeforeEach
    @AfterEach
    fun reset() = ledger.reset()

    @Test
    fun `새 형식 초안을 승인하면 approved 만, 거절하면 rejected 만 돌려준다`() {
        val approved = tools.answerTemplate(proposal("새카드 {amount}원 {merchant}", "새카드 100원 가게").id, true)
        assertThat(approved.approved?.template?.pattern).isEqualTo("새카드 {amount}원 {merchant}")
        assertThat(approved.rejected).isNull()

        val waiting = proposal("헌카드 {amount}원 {merchant}", "헌카드 100원 가게")
        assertThat(tools.templates().openProposals.map { it.id }).containsExactly(waiting.id)
        val rejected = tools.answerTemplate(waiting.id, false)
        assertThat(rejected.approved).isNull()
        assertThat(rejected.rejected?.status).isEqualTo(LedgerTemplateProposalStatus.REJECTED)

        approved.approved?.template?.let { tools.deleteTemplate(it.id) }
    }

    private fun proposal(pattern: String, body: String): LedgerTemplateProposal {
        val raw = rawMessageRepository.save(LedgerRawMessage(LedgerToolsFixture.CHAT_ID, LedgerRawSource.entries.first(), null, body, body.sha256(), clock.now()))
        return proposalRepository.save(LedgerTemplateProposal(LedgerToolsFixture.CHAT_ID, raw.id, "새 형식", pattern, null, true))
    }
}
