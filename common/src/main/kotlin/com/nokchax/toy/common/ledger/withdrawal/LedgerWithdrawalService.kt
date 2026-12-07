package com.nokchax.toy.common.ledger.withdrawal

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 은행 출금 알림을 결제로 넣을 상대 (전세대출 이자 계좌, 월세 받는 사람 등).
 * 출금 알림의 받는 쪽(사람 이름 · 계좌번호)이 가맹점 이름이다. 정한 상대의 출금만 결제가 되고, 나머지 출금(이체 등)은 원문만 남는다.
 * 늘 같은 지출이라 묻지 않고, 정한 이름 · 분류로 바로 넣는다.
 */
@Service
class LedgerWithdrawalService(
    private val merchantRepository: LedgerMerchantRepository,
    private val categoryService: LedgerCategoryService,
) {
    @Transactional(readOnly = true)
    fun list(chatId: Long): List<WithdrawalTarget> = merchantRepository.findAllByChatIdAndRecordWithdrawalsOrderById(chatId, true).map { view(it) }

    /** counterparty: 출금 알림에 찍힌 받는 쪽 그대로. name: 가계부에 보일 이름 (없으면 counterparty). category: "대분류 > 소분류" */
    @Transactional
    fun add(chatId: Long, counterparty: String, name: String?, category: String): WithdrawalTarget {
        val rawName = counterparty.trim().ifEmpty { botError("출금 알림의 받는 쪽을 줘라옹") }.ellipsis(LedgerMerchant.RAW_NAME_LENGTH)
        // 사람이 고른 분류라 비슷한 것으로 맞추지 않고 목록에 있어야 한다
        val wanted = Category.parse(category)
        val resolved = categoryService.list(chatId).firstOrNull { it == wanted } ?: botError("없는 분류다옹: $category (분류 목록에 있는 이름으로)")
        val shown = (name?.trim()?.ifEmpty { null } ?: rawName).ellipsis(LedgerMerchant.DISPLAY_NAME_LENGTH)
        val merchant = merchantRepository.findByChatIdAndRawName(chatId, rawName)
            ?: merchantRepository.save(LedgerMerchant(chatId, rawName, shown))
        merchant.recordWithdrawals(shown, resolved)
        return view(merchant)
    }

    @Transactional
    fun remove(chatId: Long, counterparty: String): WithdrawalTarget {
        val merchant = merchantRepository.findByChatIdAndRawName(chatId, counterparty.trim().ellipsis(LedgerMerchant.RAW_NAME_LENGTH))
            ?.takeIf { it.recordWithdrawals }
            ?: botError("출금을 기록하는 상대가 아니다옹: $counterparty")
        merchant.stopRecordingWithdrawals()
        return view(merchant)
    }

    private fun view(m: LedgerMerchant) = WithdrawalTarget(m.rawName, m.displayName, m.category?.label, m.recordWithdrawals)
}

/** 출금을 결제로 넣을 상대: 알림의 받는 쪽, 가계부에 보일 이름, 분류 */
data class WithdrawalTarget(
    val counterparty: String,
    val name: String,
    val category: String?,
    val recording: Boolean,
)
