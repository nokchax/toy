package com.nokchax.toy.common.domain.apilog

import com.nokchax.toy.common.domain.BaseEntity
import com.nokchax.toy.common.function.ellipsis
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository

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

    @Column(nullable = false, columnDefinition = LONGTEXT)
    val requestBody: String,

    @Column(columnDefinition = LONGTEXT)
    val responseBody: String?,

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
        private const val LONGTEXT = "longtext"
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
