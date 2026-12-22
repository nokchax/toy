package com.nokchax.toy.common.ledger.category

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerCategoryEntry
import com.nokchax.toy.common.domain.ledger.LedgerCategoryRepository
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.exception.botError
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class LedgerCategoryService(
    private val categoryRepository: LedgerCategoryRepository,
    private val itemRepository: LedgerItemRepository,
    private val transactionRepository: LedgerTransactionRepository,
    private val merchantRepository: LedgerMerchantRepository,
) {

    @Transactional
    fun list(chatId: Long): List<Category> = entries(chatId).map { it.category }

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

    @Transactional
    fun remove(chatId: Long, major: String, minor: String?): Category {
        val target = if (minor == null) removeMajor(chatId, major) else removeMinor(chatId, major, minor)
        itemRepository.moveCategory(chatId, major, minor, target.major, target.minor)
        transactionRepository.moveCategory(chatId, major, minor, target.major, target.minor)
        merchantRepository.moveCategory(chatId, major, minor, target.major, target.minor)
        return target
    }

    @Transactional
    fun resolve(chatId: Long, label: String): Category {
        val wanted = Category.parse(label)
        val all = list(chatId)
        return all.firstOrNull { it == wanted }
            ?: all.firstOrNull { it.major == wanted.major && it.minor == null }
            ?: Category.UNKNOWN
    }

    /** 대분류를 지우면 쓰던 결제는 "기타" 로 옮긴다 */
    private fun removeMajor(chatId: Long, major: String): Category {
        if (major == Category.UNKNOWN.major) botError("'${Category.UNKNOWN.major}' 는 지울 수 없다옹")
        val rows = categoryRepository.findAllByChatIdAndMajor(chatId, major).ifEmpty { botError("없는 분류다옹: $major") }
        categoryRepository.deleteAll(rows)
        return Category.UNKNOWN
    }

    /** 소분류를 지우면 쓰던 결제는 같은 대분류의 "기타" 로, 그것도 없으면 대분류로만 옮긴다 */
    private fun removeMinor(chatId: Long, major: String, minor: String): Category {
        val row = categoryRepository.findByChatIdAndMajorAndMinor(chatId, major, minor) ?: botError("없는 분류다옹: $major${Category.SEPARATOR}$minor")
        categoryRepository.delete(row)
        if (minor == ETC_MINOR) return Category(major)
        return Category(major, categoryRepository.findByChatIdAndMajorAndMinor(chatId, major, ETC_MINOR)?.minor)
    }

    private fun entries(chatId: Long): List<LedgerCategoryEntry> = categoryRepository.findAllByChatIdOrderBySortOrderAscIdAsc(chatId)

    private fun validName(name: String): String {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) botError("분류 이름이 비어있다옹")
        if (trimmed.contains(">")) botError("분류 이름에 > 는 쓸 수 없다옹")
        if (trimmed.length > LedgerCategoryEntry.NAME_LENGTH) botError("분류 이름은 ${LedgerCategoryEntry.NAME_LENGTH}자까지다옹")
        return trimmed
    }

    companion object {
        private const val ETC_MINOR = "기타"
    }
}
