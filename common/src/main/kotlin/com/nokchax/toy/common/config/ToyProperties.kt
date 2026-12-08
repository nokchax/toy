package com.nokchax.toy.common.config

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("toy")
data class ToyProperties(
    val ownerChatId: Long = 0,
)
