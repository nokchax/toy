package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table

/** 가맹점. 알림에 처음 찍힐 때 자동으로 생긴다 */
@Entity
@Table(name = "ledger_merchants")
class LedgerMerchant(
    @Column(nullable = false)
    val chatId: Long,

    /** 알림에 찍힌 이름 그대로 */
    @Column(nullable = false, length = RAW_NAME_LENGTH)
    val rawName: String,

    /** 묶어 볼 이름 (스타벅스강남점 → 스타벅스). 지금은 rawName 과 같다 */
    @Column(nullable = false, length = DISPLAY_NAME_LENGTH)
    var displayName: String,
) : BaseEntity() {
    companion object {
        const val RAW_NAME_LENGTH = 128
        const val DISPLAY_NAME_LENGTH = 64
    }
}
