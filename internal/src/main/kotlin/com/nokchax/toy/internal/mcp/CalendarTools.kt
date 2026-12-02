package com.nokchax.toy.internal.mcp

import com.nokchax.toy.common.calendar.CalendarEventView
import com.nokchax.toy.common.calendar.CalendarService
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.stereotype.Component

/** 구글 캘린더 MCP 도구: 설정한 캘린더(기본 캘린더) 하나의 일정 조회 · 등록 · 수정 · 삭제 (조회에는 공휴일 · 기념일도). 알림은 캘린더 기본 알림을 쓴다 */
@Component
class CalendarTools(
    private val calendarService: CalendarService,
) {
    @McpTool(
        name = "calendar_list",
        description = "구글 캘린더 일정 목록 (한국 시간, 시작 순, 반복 일정은 회차마다). 시각은 \"yyyy-MM-dd HH:mm\", 하루 종일이면 \"yyyy-MM-dd\"(끝은 포함하는 마지막 날). " +
            "고치거나 지울 일정의 id 도 여기서 찾는다. 대한민국 공휴일 · 기념일도 섞여 나온다: holiday 가 PUBLIC(쉬는 공휴일 · 대체공휴일) · OBSERVANCE(쉬지 않는 기념일)인 것은 " +
            "구글 공휴일 캘린더라 고치거나 지울 수 없다",
    )
    fun list(
        @McpToolParam(description = "시작 날짜 yyyy-MM-dd. 없으면 오늘", required = false) from: String?,
        @McpToolParam(description = "끝 날짜 yyyy-MM-dd (그날 포함). 없으면 시작부터 7일, 최대 92일", required = false) to: String?,
        @McpToolParam(description = "제목 · 장소 · 메모 검색어", required = false) query: String?,
    ): List<CalendarEventView> = calendarService.list(from, to, query)

    @McpTool(name = "calendar_add", description = "구글 캘린더에 일정 등록. 등록한 일정(id 포함)을 돌려준다")
    fun add(
        @McpToolParam(description = "제목") title: String,
        @McpToolParam(description = "시작. 시각은 yyyy-MM-ddTHH:mm (한국 시간), 하루 종일은 yyyy-MM-dd") start: String,
        @McpToolParam(description = "끝 (시작과 같은 형식). 없으면 시각은 1시간, 하루 종일은 그날 하루. 하루 종일의 끝은 포함하는 마지막 날", required = false) end: String?,
        @McpToolParam(description = "장소", required = false) location: String?,
        @McpToolParam(description = "메모", required = false) memo: String?,
    ): CalendarEventView = calendarService.add(title, start, end, location, memo)

    @McpTool(
        name = "calendar_update",
        description = "구글 캘린더 일정 고치기. 넘긴 것만 바꾼다. 시작만 바꾸면 길이를 유지하고, 끝만 바꾸면 시작은 그대로. 반복 일정은 그 회차만 바뀐다",
    )
    fun update(
        @McpToolParam(description = "일정 id (calendar_list 로 찾은 것)") eventId: String,
        @McpToolParam(description = "새 제목", required = false) title: String?,
        @McpToolParam(description = "새 시작 (yyyy-MM-ddTHH:mm 또는 하루 종일 yyyy-MM-dd)", required = false) start: String?,
        @McpToolParam(description = "새 끝 (시작과 같은 형식)", required = false) end: String?,
        @McpToolParam(description = "새 장소. \"\" 면 지운다", required = false) location: String?,
        @McpToolParam(description = "새 메모. \"\" 면 지운다", required = false) memo: String?,
    ): CalendarEventView = calendarService.update(eventId, title, start, end, location, memo)

    @McpTool(name = "calendar_delete", description = "구글 캘린더 일정 지우기. 지운 일정을 돌려준다. 반복 일정은 그 회차만 지운다")
    fun delete(
        @McpToolParam(description = "일정 id (calendar_list 로 찾은 것)") eventId: String,
    ): CalendarEventView = calendarService.delete(eventId)
}
