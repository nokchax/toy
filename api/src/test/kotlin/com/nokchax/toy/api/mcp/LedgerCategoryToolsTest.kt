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

@SpringBootTest
@ActiveProfiles("test")
class LedgerCategoryToolsTest(
    @Autowired private val tools: LedgerCategoryTools,
    @Autowired private val ledger: LedgerToolsFixture,
) {
    @BeforeEach
    @AfterEach
    fun reset() = ledger.reset()

    @Test
    fun `분류를 더하고, 지우면 품목을 옮길 분류를 알려 주고, 없는 분류는 지우지 못한다`() {
        assertThat(tools.addCategory("취미", "보드게임")).contains("취미", "취미 > 보드게임")
        assertThat(tools.deleteCategory("취미", "보드게임")).isEqualTo("취미")
        assertThat(tools.deleteCategory("취미", null)).isEqualTo("기타")
        assertThatThrownBy { tools.deleteCategory("취미", null) }.isInstanceOf(BotException::class.java)
    }
}
