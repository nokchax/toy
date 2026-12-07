package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository

/** 분류 한 줄. minor 가 빈 문자열이면 대분류 자체다 */
@Entity
@Table(name = "ledger_categories")
class LedgerCategoryEntry(
    @Column(nullable = false)
    val chatId: Long,

    @Column(nullable = false, length = NAME_LENGTH)
    val major: String,

    @Column(nullable = false, length = NAME_LENGTH)
    val minor: String,

    @Column(nullable = false)
    val sortOrder: Int,
) : BaseEntity() {
    val category: Category get() = Category(major, minor.ifEmpty { null })

    companion object {
        const val NAME_LENGTH = 32
    }
}

/** 품목 · 결제의 분류. 소분류가 없으면 minor = null */
data class Category(
    val major: String,
    val minor: String? = null,
) {
    /** "식비 > 배달", "교통" */
    val label: String get() = if (minor == null) major else "$major$SEPARATOR$minor"

    companion object {
        const val SEPARATOR = " > "

        /** 분류를 고르지 못했을 때 */
        val UNKNOWN = Category("기타")

        fun parse(label: String): Category {
            val parts = label.split(">").map { it.trim() }.filter { it.isNotEmpty() }
            return Category(parts.firstOrNull() ?: UNKNOWN.major, parts.getOrNull(1))
        }
    }
}

interface LedgerCategoryRepository : JpaRepository<LedgerCategoryEntry, Long> {
    fun findAllByChatIdOrderBySortOrderAscIdAsc(chatId: Long): List<LedgerCategoryEntry>

    fun findByChatIdAndMajorAndMinor(chatId: Long, major: String, minor: String): LedgerCategoryEntry?

    fun findAllByChatIdAndMajor(chatId: Long, major: String): List<LedgerCategoryEntry>
}
