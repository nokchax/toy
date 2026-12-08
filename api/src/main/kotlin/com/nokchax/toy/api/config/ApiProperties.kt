package com.nokchax.toy.api.config

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("toy.api")
data class ApiProperties(
    val apiKey: String = "",
    val logsUrl: String = "",
)
