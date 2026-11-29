package com.nokchax.toy.common.domain.ledger

import org.springframework.data.jpa.repository.JpaRepository

interface LedgerRawMessageRepository : JpaRepository<LedgerRawMessage, Long> {
    fun existsByChatIdAndBodyHash(chatId: Long, bodyHash: String): Boolean

    fun findAllByChatIdOrderByIdDesc(chatId: Long): List<LedgerRawMessage>
}
