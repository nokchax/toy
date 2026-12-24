package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.exception.BotException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import java.time.Clock
import java.time.YearMonth

@SpringBootTest
@ActiveProfiles("test")
class LedgerReportToolsTest(
    @Autowired private val tools: LedgerReportTools,
    @Autowired private val clock: Clock,
    @Autowired private val ledger: LedgerToolsFixture,
) {
    @BeforeEach
    @AfterEach
    fun reset() = ledger.reset()

    @Test
    fun `요약은 트랜잭션 프록시를 거쳐 불러도 된다 (예전에는 clock 이 null 이라 실패)`() {
        ledger.payment()

        assertThat(tools.summary().month.amount).isEqualByComparingTo("18100")
    }

    @Test
    fun `한 달 결산은 달이 없으면 이번 달, 있으면 그 달을 본다`() {
        assertThat(tools.monthReport(null).month).isEqualTo(YearMonth.now(clock))
        assertThat(tools.monthReport("2026-11").month).isEqualTo(YearMonth.of(2026, 11))
    }

    @Test
    fun `한 달 결산은 달 형식이 틀리면 어떻게 줘야 하는지 말한다`() {
        assertThatThrownBy { tools.monthReport("11월") }.isInstanceOf(BotException::class.java).hasMessage("달은 yyyy-MM 으로 줘라옹: 11월")
    }
}
