package com.nokchax.toy.internal.config

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("toy.internal")
data class InternalProperties(
    val apiKey: String = "",
    val logsUrl: String = "",
)
