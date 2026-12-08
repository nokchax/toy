package com.nokchax.toy.common.calendar

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("toy.calendar")
data class CalendarProperties(
    /** 쓸 캘린더 id. 기본 캘린더면 그 구글 계정 이메일 (서비스 계정에 "일정 변경" 권한으로 공유해 둔다) */
    val calendarId: String = "",
    val serviceAccountKey: String = "",
    val baseUrl: String = "https://www.googleapis.com/calendar/v3",
    val holidayCalendarId: String = "ko.south_korea#holiday@group.v.calendar.google.com",
    val officialHolidayCalendarId: String = "ko.south_korea.official#holiday@group.v.calendar.google.com",
) {
    val enabled: Boolean get() = calendarId.isNotBlank() && serviceAccountKey.isNotBlank()
}
