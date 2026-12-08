package com.nokchax.toy.bot.config

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("toy.telegram")
data class TelegramProperties(
    val token: String = "",
    val allowedChatIds: Set<Long> = emptySet(),
) {
    val enabled: Boolean get() = token.isNotBlank()
}
