package com.nokchax.toy.web.config

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("toy.web")
data class WebProperties(
    /** 네이버 로그인 API 가 주는 회원 id 는 앱마다 다르다 */
    val naverAllowedIds: Set<String> = emptySet(),
) {
    fun allows(naverId: String): Boolean = naverId.isNotEmpty() && naverAllowedIds.any { it.trim() == naverId }
}
