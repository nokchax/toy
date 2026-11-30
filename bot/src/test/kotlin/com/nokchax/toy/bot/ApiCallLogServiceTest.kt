package com.nokchax.toy.bot

import com.nokchax.toy.common.apilog.ApiCallLogService
import com.nokchax.toy.common.domain.apilog.ApiCallLog
import com.nokchax.toy.common.domain.apilog.ApiCallLogRepository
import com.nokchax.toy.common.domain.apilog.ApiCallStatus
import com.nokchax.toy.common.domain.apilog.ApiProvider
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

@SpringBootTest
@ActiveProfiles("test")
class ApiCallLogServiceTest(
    @Autowired private val service: ApiCallLogService,
    @Autowired private val repository: ApiCallLogRepository,
    @Autowired private val transactionManager: PlatformTransactionManager,
) {
    private fun entry(operation: String) = ApiCallLog(
        provider = ApiProvider.ANTHROPIC,
        operation = operation,
        model = "claude-opus-5-5",
        status = ApiCallStatus.SUCCESS,
        httpStatus = null,
        requestBody = "{\"messages\":[]}".repeat(10_000),
        responseBody = "{\"content\":[]}",
        error = null,
        inputTokens = 120,
        outputTokens = 30,
        cacheReadInputTokens = null,
        cacheCreationInputTokens = null,
        durationMs = 850,
    )

    @Test
    fun `긴 본문도 저장하고, 부른 쪽 트랜잭션이 롤백돼도 남는다`() {
        repository.deleteAll()

        TransactionTemplate(transactionManager).executeWithoutResult {
            service.record(entry("ledger.answer"))
            it.setRollbackOnly()
        }

        val saved = repository.findTop20ByOrderByIdDesc().single()
        assertThat(saved.operation).isEqualTo("ledger.answer")
        assertThat(saved.requestBody).hasSize(150_000)
        assertThat(saved.inputTokens).isEqualTo(120)
    }

    @Test
    fun `base64 덩어리는 길이만 남긴다`() {
        val json = """{"type":"base64","media_type":"image/jpeg","data":"${"A".repeat(300)}"},{"data":"short"}"""

        assertThat(ApiCallLogService.stripBase64(json)).isEqualTo("""{"type":"base64","media_type":"image/jpeg","data":"(base64 300자 생략)"},{"data":"short"}""")
    }
}
