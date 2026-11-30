package com.nokchax.toy.internal.config

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("toy.internal")
data class InternalProperties(
    /** REST API · MCP 호출에 필요한 키. 비어 있으면 /health 외 모든 요청을 거부한다. */
    val apiKey: String = "",
    /** 앱 로그를 모아 둔 OpenSearch 주소 (MCP app_logs). 비어 있으면 로그 검색을 쓰지 않는다 */
    val logsUrl: String = "",
)
