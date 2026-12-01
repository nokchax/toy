package com.nokchax.toy.internal.calendar

import org.springframework.boot.context.properties.ConfigurationProperties

/** 구글 캘린더 (MCP calendar_*). 둘 중 하나라도 비어 있으면 캘린더 도구가 "설정이 없다" 고 거절한다 */
@ConfigurationProperties("toy.calendar")
data class CalendarProperties(
    /** 쓸 캘린더 id. 기본 캘린더면 그 구글 계정 이메일 (서비스 계정에 "일정 변경" 권한으로 공유해 둔다) */
    val calendarId: String = "",
    /** 서비스 계정 키 JSON 을 base64 로 한 줄로 만든 것 (JSON 그대로도 받는다) */
    val serviceAccountKey: String = "",
    val baseUrl: String = "https://www.googleapis.com/calendar/v3",
) {
    val enabled: Boolean get() = calendarId.isNotBlank() && serviceAccountKey.isNotBlank()
}
