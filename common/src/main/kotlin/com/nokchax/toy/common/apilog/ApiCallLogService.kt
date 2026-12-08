package com.nokchax.toy.common.apilog

import com.nokchax.toy.common.domain.apilog.ApiCallLog
import com.nokchax.toy.common.domain.apilog.ApiCallLogRepository
import com.nokchax.toy.common.domain.apilog.ApiCallStatus
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate

@Service
class ApiCallLogService(
    private val repository: ApiCallLogRepository,
    transactionManager: PlatformTransactionManager,
) {
    private val log = KotlinLogging.logger {}
    private val transaction = TransactionTemplate(transactionManager).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    fun record(entry: ApiCallLog) {
        val id = try {
            transaction.execute { repository.save(entry).id }
        } catch (e: Exception) {
            log.warn(e) { "API 호출 기록 실패: ${entry.provider} ${entry.operation}" }
            null
        }
        withLogFields(LogFields.API_CALL_LOG_ID to id) {
            val tokens = entry.inputTokens?.let { "토큰 in=$it out=${entry.outputTokens ?: "-"} cache=${entry.cacheReadInputTokens ?: "-"}, " } ?: ""
            val summary = "API 호출 ${entry.provider} ${entry.operation}${entry.model?.let { " $it" } ?: ""} → ${entry.status}${entry.httpStatus?.let { " ($it)" } ?: ""}, " +
                "$tokens${entry.durationMs}ms"
            if (entry.status == ApiCallStatus.SUCCESS) log.info { summary } else log.warn { "$summary: ${entry.error}" }
        }
    }

    companion object {
        private val BASE64_DATA = Regex(""""data"\s*:\s*"([A-Za-z0-9+/=]{200,})"""")

        fun stripBase64(json: String): String = BASE64_DATA.replace(json) { """"data":"(base64 ${it.groupValues[1].length}자 생략)"""" }
    }
}
