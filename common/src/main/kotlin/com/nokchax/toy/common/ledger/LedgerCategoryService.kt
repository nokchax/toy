package com.nokchax.toy.common.ledger

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerCategoryEntry
import com.nokchax.toy.common.domain.ledger.LedgerCategoryRepository
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.exception.botError
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 가계부 분류 (대분류 > 소분류). 텔레그램 /lg cat 으로 추가 · 삭제하고, LLM 은 이 목록 안에서 고른다.
 * 처음 쓸 때 기본 분류를 채운다.
 */
@Service
class LedgerCategoryService(
    private val categoryRepository: LedgerCategoryRepository,
    private val itemRepository: LedgerItemRepository,
    private val transactionRepository: LedgerTransactionRepository,
) {

    /** 분류 목록 (대분류 뒤에 그 소분류). 대분류만 있는 줄도 들어 있다 */
    @Transactional
    fun list(chatId: Long): List<Category> = entries(chatId).map { it.category }

    /** LLM 에 보여 줄 분류: 소분류가 있는 대분류는 소분류만, 없는 대분류는 대분류 자체 */
    @Transactional
    fun choices(chatId: Long): List<Category> {
        val all = list(chatId)
        val withMinor = all.filter { it.minor != null }.map { it.major }.toSet()
        return all.filter { it.minor != null || it.major !in withMinor }
    }

    @Transactional
    fun add(chatId: Long, major: String, minor: String?): Category {
        val majorName = validName(major)
        val minorName = minor?.let { validName(it) }
        val all = entries(chatId)
        val next = (all.maxOfOrNull { it.sortOrder } ?: 0) + 1

        if (all.none { it.major == majorName && it.minor.isEmpty() }) {
            categoryRepository.save(LedgerCategoryEntry(chatId, majorName, "", next))
        }
        if (minorName == null) return Category(majorName)
        if (all.any { it.major == majorName && it.minor == minorName }) botError("이미 있는 분류다옹: $majorName${Category.SEPARATOR}$minorName")
        categoryRepository.save(LedgerCategoryEntry(chatId, majorName, minorName, next + 1))
        return Category(majorName, minorName)
    }

    /**
     * 분류를 지운다. 그 분류의 품목 · 결제는 옮긴다:
     * 소분류는 같은 대분류의 "기타" 소분류(없으면 대분류만)로, 대분류는 "기타" 로.
     */
    @Transactional
    fun remove(chatId: Long, major: String, minor: String?): Category {
        entries(chatId)
        val target = if (minor == null) {
            if (major == Category.UNKNOWN.major) botError("'${Category.UNKNOWN.major}' 는 지울 수 없다옹")
            val rows = categoryRepository.findAllByChatIdAndMajor(chatId, major).ifEmpty { botError("없는 분류다옹: $major") }
            categoryRepository.deleteAll(rows)
            Category.UNKNOWN
        } else {
            val row = categoryRepository.findByChatIdAndMajorAndMinor(chatId, major, minor) ?: botError("없는 분류다옹: $major${Category.SEPARATOR}$minor")
            categoryRepository.delete(row)
            val etc = categoryRepository.findByChatIdAndMajorAndMinor(chatId, major, ETC_MINOR)?.takeIf { minor != ETC_MINOR }
            Category(major, etc?.minor)
        }
        itemRepository.moveCategory(chatId, major, minor, target.major, target.minor)
        transactionRepository.moveCategory(chatId, major, minor, target.major, target.minor)
        return target
    }

    /** LLM 이 고른 이름을 목록의 분류로 맞춘다. 소분류가 목록에 없으면 대분류만, 대분류도 없으면 "기타" */
    @Transactional
    fun resolve(chatId: Long, label: String): Category {
        val wanted = Category.parse(label)
        val all = list(chatId)
        return all.firstOrNull { it == wanted }
            ?: all.firstOrNull { it.major == wanted.major && it.minor == null }
            ?: Category.UNKNOWN
    }

    private fun entries(chatId: Long): List<LedgerCategoryEntry> {
        categoryRepository.findAllByChatIdOrderBySortOrderAscIdAsc(chatId).takeIf { it.isNotEmpty() }?.let { return it }
        var order = 0
        val defaults = DEFAULTS.flatMap { (major, minors) -> listOf(major to "") + minors.map { major to it } }
            .map { (major, minor) -> LedgerCategoryEntry(chatId, major, minor, ++order) }
        return categoryRepository.saveAll(defaults)
    }

    private fun validName(name: String): String {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) botError("분류 이름이 비어있다옹")
        if (trimmed.contains(">")) botError("분류 이름에 > 는 쓸 수 없다옹")
        if (trimmed.length > LedgerCategoryEntry.NAME_LENGTH) botError("분류 이름은 ${LedgerCategoryEntry.NAME_LENGTH}자까지다옹")
        return trimmed
    }

    companion object {
        private const val ETC_MINOR = "기타"

        /** 처음 채우는 분류 */
        val DEFAULTS: List<Pair<String, List<String>>> = listOf(
            "식비" to listOf("외식", "배달", "데이트", "식재료", "간식/카페", "술/회식", "기타"),
            "교통" to emptyList(),
            "쇼핑" to emptyList(),
            "구독" to emptyList(),
            "주거/통신" to emptyList(),
            "의료" to emptyList(),
            "문화/여가" to emptyList(),
            "기타" to emptyList(),
        )
    }
}
