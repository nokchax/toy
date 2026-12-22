package com.nokchax.toy.web.hook

import org.springframework.boot.context.properties.ConfigurationProperties
import java.security.MessageDigest

@ConfigurationProperties("toy.hook")
data class HookProperties(
    val apiKey: String = "",
    val maxRequestsPerMinute: Int = 30,
) {
    /** 키를 정하지 않았으면 모두 거절한다. 비교 시간으로 키를 짐작하지 못하게 [MessageDigest.isEqual] 로 비교한다 */
    fun accepts(key: String): Boolean = apiKey.isNotBlank() && MessageDigest.isEqual(apiKey.toByteArray(), key.toByteArray())
}
