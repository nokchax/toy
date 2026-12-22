package com.nokchax.toy.bot.ledger

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("toy.ledger.llm")
data class LedgerLlmProperties(
    val apiKey: String = "",
    val model: String = "claude-opus-5-5",
    val effort: String = "low",
)
