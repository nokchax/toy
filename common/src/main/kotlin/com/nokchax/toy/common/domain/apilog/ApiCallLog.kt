package com.nokchax.toy.common.domain.apilog

import com.nokchax.toy.common.domain.BaseEntity
import com.nokchax.toy.common.function.ellipsis
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository

/** 외부 API 요청 · 응답 한 번. 본문만 저장하고 헤더(API 키)는 저장하지 않는다 */
@Entity
@Table(name = "api_call_logs")
class ApiCallLog(
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    val provider: ApiProvider,

    @Column(nullable = false, length = 64)
    val operation: String,

    @Column(length = 64)
    val model: String? = null,

    val httpStatus: Int?,

    /** longtext. 테스트 H2 는 longtext 를 varchar 로 다뤄서 @Lob(clob) 대신 컬럼 정의로 맞춘다 */
    @Column(nullable = false, columnDefinition = TEXT)
    val requestBody: String,

    @Column(columnDefinition = TEXT)
    val responseBody: String?,

    /** 실패 이유. 있으면 FAILED, 없으면 SUCCESS */
    error: String?,

    val inputTokens: Long? = null,

    val outputTokens: Long? = null,

    val cacheReadInputTokens: Long? = null,

    val cacheCreationInputTokens: Long? = null,

    @Column(nullable = false)
    val durationMs: Long,
) : BaseEntity() {
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    val status: ApiCallStatus = if (error == null) ApiCallStatus.SUCCESS else ApiCallStatus.FAILED

    @Column(length = ERROR_LENGTH)
    val error: String? = error?.ellipsis(ERROR_LENGTH)

    companion object {
        const val ERROR_LENGTH = 1000
        private const val TEXT = "longtext"
    }
}

enum class ApiProvider {
    ANTHROPIC,
    GOOGLE_CALENDAR,
}

enum class ApiCallStatus {
    SUCCESS,
    FAILED,
}

interface ApiCallLogRepository : JpaRepository<ApiCallLog, Long> {
    fun findTop20ByOrderByIdDesc(): List<ApiCallLog>
}
