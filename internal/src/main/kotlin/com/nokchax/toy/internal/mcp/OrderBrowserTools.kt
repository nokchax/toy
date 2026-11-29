package com.nokchax.toy.internal.mcp

import com.nokchax.toy.crawl.order.ApiResponse
import com.nokchax.toy.crawl.order.LoginStatus
import com.nokchax.toy.crawl.order.OrderBrowser
import com.nokchax.toy.crawl.order.PageSnapshot
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.stereotype.Component
import java.time.Duration

/**
 * 주문내역 수집 준비 (7단계 "먼저 확인할 것"): 로그인을 유지하는 브라우저로 판매처 페이지가 열리는지 본다.
 * 로그인은 사람이 화면 보기(noVNC, 내부망 7900 포트)로 직접 한다.
 */
@Component
class OrderBrowserTools(
    private val orderBrowser: OrderBrowser,
) {
    @McpTool(
        name = "order_browser_login",
        description = "주문내역 브라우저에 로그인 창을 연다. 사람이 내부망 noVNC(7900 포트)로 들어가 직접 로그인한다 (로그인 상태 유지 체크). " +
            "정한 시간이 지나거나 order_browser_close 를 부르면 닫히고, 쿠키는 프로필에 남는다",
    )
    fun login(
        @McpToolParam(description = "열 주소. 기본: 네이버 로그인 (로그인 뒤 네이버페이로)", required = false) url: String?,
        @McpToolParam(description = "열어 둘 시간(분). 기본 10, 최대 30", required = false) minutes: Long?,
    ): LoginStatus = orderBrowser.openLogin(url ?: NAVER_LOGIN, Duration.ofMinutes((minutes ?: 10).coerceIn(1, 30)))

    @McpTool(name = "order_browser_close", description = "열어 둔 로그인 창을 닫는다 (쿠키는 프로필에 남는다). 닫은 창이 있으면 true")
    fun close(): Boolean = orderBrowser.closeLogin()

    @McpTool(
        name = "order_browser_open",
        description = "로그인 프로필로 페이지를 열어 최종 주소 · 제목 · 본문 글자(앞부분) · 쿠키 이름을 돌려준다. " +
            "로그인 페이지로 돌아가면 로그인이 안 된 것, 빈 화면 · 차단 문구면 자동화 브라우저를 막는 것",
    )
    fun open(
        @McpToolParam(description = "열 주소. 예: https://pay.naver.com/pc/history", required = true) url: String,
        @McpToolParam(description = "돌려받을 본문 최대 글자 수. 기본 4000", required = false) maxChars: Int?,
    ): PageSnapshot = orderBrowser.inspect(url, (maxChars ?: 4000).coerceIn(100, 20000))

    @McpTool(
        name = "order_browser_get",
        description = "로그인 프로필로 pageUrl 을 연 뒤 그 페이지 안에서 apiUrl 을 GET 으로 부른다 (쿠키 포함). " +
            "order_browser_open 의 dataRequests 에서 찾은 데이터 주소의 응답(JSON 등)을 보는 용도. GET 만 한다",
    )
    fun get(
        @McpToolParam(description = "먼저 열 페이지 (같은 도메인 쿠키 · CORS 를 맞추려고). 예: https://pay.naver.com/pc/history", required = true) pageUrl: String,
        @McpToolParam(description = "부를 데이터 주소", required = true) apiUrl: String,
        @McpToolParam(description = "돌려받을 본문 최대 글자 수. 기본 8000", required = false) maxChars: Int?,
    ): ApiResponse = orderBrowser.get(pageUrl, apiUrl, (maxChars ?: 8000).coerceIn(100, 50000))

    companion object {
        private const val NAVER_LOGIN = "https://nid.naver.com/nidlogin.login?url=https%3A%2F%2Fpay.naver.com%2F"
    }
}
