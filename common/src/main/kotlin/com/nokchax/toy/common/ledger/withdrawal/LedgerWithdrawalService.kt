package com.nokchax.toy.common.ledger.withdrawal

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.findOrCreate
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.function.trimToNull
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class LedgerWithdrawalService(
    private val merchantRepository: LedgerMerchantRepository,
    private val categoryService: LedgerCategoryService,
) {
    @Transactional(readOnly = true)
    fun list(chatId: Long): List<WithdrawalTarget> = merchantRepository.findAllByChatIdAndRecordWithdrawalsOrderById(chatId, true).map { WithdrawalTarget.of(it) }

    @Transactional
    fun add(chatId: Long, counterparty: String, name: String?, category: String): WithdrawalTarget {
        val rawName = (counterparty.trimToNull() ?: botError("출금 알림의 받는 쪽을 줘라옹")).ellipsis(LedgerMerchant.RAW_NAME_LENGTH)
        val wanted = Category.parse(category)
        val resolved = categoryService.list(chatId).firstOrNull { it == wanted } ?: botError("없는 분류다옹: $category (분류 목록에 있는 이름으로)")
        val shown = (name.trimToNull() ?: rawName).ellipsis(LedgerMerchant.DISPLAY_NAME_LENGTH)
        val merchant = merchantRepository.findOrCreate(chatId, rawName)
        merchant.recordWithdrawals(shown, resolved)
        return WithdrawalTarget.of(merchant)
    }

    @Transactional
    fun remove(chatId: Long, counterparty: String): WithdrawalTarget {
        val merchant = merchantRepository.findByChatIdAndRawName(chatId, counterparty.trim().ellipsis(LedgerMerchant.RAW_NAME_LENGTH))
            ?.takeIf { it.recordWithdrawals }
            ?: botError("출금을 기록하는 상대가 아니다옹: $counterparty")
        merchant.stopRecordingWithdrawals()
        return WithdrawalTarget.of(merchant)
    }
}

data class WithdrawalTarget(
    val counterparty: String,
    val name: String,
    val category: String?,
    val recording: Boolean,
) {
    companion object {
        fun of(merchant: LedgerMerchant) = WithdrawalTarget(merchant.rawName, merchant.displayName, merchant.category?.label, merchant.recordWithdrawals)
    }
}
