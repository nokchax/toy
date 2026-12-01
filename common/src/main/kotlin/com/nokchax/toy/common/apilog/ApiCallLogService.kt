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

/**
 * 외부 API 호출 기록. 부른 쪽 트랜잭션이 롤백돼도 남도록 따로 커밋하고,
 * 기록이 실패해도 API 호출 결과에는 영향을 주지 않는다 (경고만 남김. 커밋 실패도 여기서 잡는다).
 */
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
        // 본문은 api_call_logs 에만 남기고 로그에는 요약과 id 만
        withLogFields(LogFields.API_CALL_LOG_ID to id) {
            // 토큰은 LLM 호출에만 있다
            val tokens = entry.inputTokens?.let { "토큰 in=$it out=${entry.outputTokens ?: "-"} cache=${entry.cacheReadInputTokens ?: "-"}, " } ?: ""
            val summary = "API 호출 ${entry.provider} ${entry.operation}${entry.model?.let { " $it" } ?: ""} → ${entry.status}${entry.httpStatus?.let { " ($it)" } ?: ""}, " +
                "$tokens${entry.durationMs}ms"
            if (entry.status == ApiCallStatus.SUCCESS) log.info { summary } else log.warn { "$summary: ${entry.error}" }
        }
    }

    companion object {
        private val BASE64_DATA = Regex(""""data"\s*:\s*"([A-Za-z0-9+/=]{200,})"""")

        /** 사진 같은 base64 덩어리는 길이만 남긴다 */
        fun stripBase64(json: String): String = BASE64_DATA.replace(json) { """"data":"(base64 ${it.groupValues[1].length}자 생략)"""" }
    }
}
