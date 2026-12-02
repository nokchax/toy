package com.nokchax.toy.common.calendar

import org.springframework.boot.context.properties.ConfigurationProperties

/** 구글 캘린더 (MCP calendar_*). 둘 중 하나라도 비어 있으면 캘린더 도구가 "설정이 없다" 고 거절한다 */
@ConfigurationProperties("toy.calendar")
data class CalendarProperties(
    /** 쓸 캘린더 id. 기본 캘린더면 그 구글 계정 이메일 (서비스 계정에 "일정 변경" 권한으로 공유해 둔다) */
    val calendarId: String = "",
    /** 서비스 계정 키 JSON 을 base64 로 한 줄로 만든 것 (JSON 그대로도 받는다) */
    val serviceAccountKey: String = "",
    val baseUrl: String = "https://www.googleapis.com/calendar/v3",
    /** 구글 공개 공휴일 캘린더 (공휴일 + 기념일). 비우면 공휴일을 넣지 않는다 */
    val holidayCalendarId: String = "ko.south_korea#holiday@group.v.calendar.google.com",
    /** 법정 공휴일만 있는 캘린더. 여기 있는 날은 쉬는 날(빨간 날), 나머지는 기념일 */
    val officialHolidayCalendarId: String = "ko.south_korea.official#holiday@group.v.calendar.google.com",
) {
    val enabled: Boolean get() = calendarId.isNotBlank() && serviceAccountKey.isNotBlank()
}
