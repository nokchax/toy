package com.nokchax.toy.bot.handler

import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.CommandRegistry
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.bot.config.TelegramProperties
import com.nokchax.toy.common.domain.crawl.CrawlStatus
import com.nokchax.toy.common.domain.crawl.FetchMethod
import com.nokchax.toy.common.domain.crawl.FilterField
import com.nokchax.toy.common.domain.crawl.FilterOp
import com.nokchax.toy.common.domain.crawl.NotifyMode
import com.nokchax.toy.common.domain.crawl.SelectorType
import com.nokchax.toy.crawl.engine.CrawlRunResult
import com.nokchax.toy.crawl.extract.ExtractedItem
import com.nokchax.toy.crawl.service.CrawlRegistrationService
import com.nokchax.toy.crawl.service.CrawlService
import com.nokchax.toy.crawl.service.CrawlValueService
import com.nokchax.toy.crawl.service.CrawlView
import com.nokchax.toy.crawl.service.FilterView
import com.nokchax.toy.crawl.service.HistoryView
import com.nokchax.toy.crawl.service.Preview
import com.nokchax.toy.crawl.service.RegisterCrawl
import com.nokchax.toy.crawl.service.RegisteredCrawl
import com.nokchax.toy.crawl.service.TrackResult
import com.nokchax.toy.crawl.service.ValueView
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.math.BigDecimal
import java.time.ZonedDateTime

class CrawlHandlerTest {
    private val service = mock(CrawlService::class.java)
    private val registrationService = mock(CrawlRegistrationService::class.java)
    private val valueService = mock(CrawlValueService::class.java)
    private val dispatcher = CommandDispatcher(CommandRegistry(listOf(CrawlHandler(service, registrationService, valueService))), TelegramProperties(allowedChatIds = setOf(1)))
    private val at = ZonedDateTime.parse("2026-12-22T15:00:00+09:00[Asia/Seoul]")

    private val crawl = CrawlView(
        id = 3,
        name = "gpu",
        url = "https://a.b",
        selector = "div.price",
        selectorType = SelectorType.CSS,
        cron = "0 */10 * * * *",
        notifyMode = NotifyMode.NEW_ITEMS,
        fetchMethod = FetchMethod.HTTP,
        active = true,
        trackValue = false,
        nextRunAt = at,
        lastRunAt = null,
        failCount = 0,
        filters = emptyList(),
    )

    private fun reply(text: String) = dispatcher.dispatch(BotRequest.parse(text, chatId = 1)!!) as TextResponse

    private fun TextResponse.callbacks() = buttons.map { row -> row.map { it.callback } }

    private fun TextResponse.labels() = buttons.map { row -> row.map { it.text } }

    @Test
    fun `상세는 설정을 줄마다 보이고 버튼은 켜짐 · 값 추이에 따라 다르다`() {
        `when`(service.get(1, 3)).thenReturn(crawl)
        val shown = reply("/cr show 3")
        assertThat(shown.text).isEqualTo(
            """
            🟢 켜짐  #3 gpu

            url: https://a.b
            selector: div.price
            주기: 10분마다 (0 */10 * * * *)
            알림: 처음 보는 항목이 생기면
            가져오기: HTTP 요청
            다음 실행: 12-22 15:00 · 마지막: -

            필터 없음 (모든 항목)
            """.trimIndent(),
        )
        assertThat(shown.callbacks()).containsExactly(listOf("/cr off 3", "/cr run 3"), listOf("/cr history 3", "/cr del 3"), listOf("/cr list"))

        val filters = listOf(FilterView(1, FilterOp.CONTAINS, "특가", FilterField.TEXT))
        `when`(service.get(1, 3)).thenReturn(crawl.copy(active = false, trackValue = true, failCount = 2, selectorType = SelectorType.XPATH, filters = filters))
        val off = reply("/cr show 3")
        assertThat(off.text).startsWith("⚪ 꺼짐").contains("(xpath)", "값 추이: 저장 중 (/cr values 3)", "다음 실행: - · ", "연속 실패: 2").endsWith("필터 (모두 만족해야 통과)\n  1. text contains \"특가\"")
        assertThat(off.callbacks()).containsExactly(listOf("/cr on 3", "/cr run 3"), listOf("/cr history 3", "/cr del 3"), listOf("/cr values 3", "/cr list"))

        assertThat(shown.labels()).containsExactly(listOf("⏸ 끄기", "🚀 지금 실행"), listOf("🧾 기록", "🗑 삭제"), listOf("📋 목록"))
        assertThat(off.labels()).containsExactly(listOf("▶️ 켜기", "🚀 지금 실행"), listOf("🧾 기록", "🗑 삭제"), listOf("📈 값 추이", "📋 목록"))
    }

    @Test
    fun `등록은 옵션을 읽고 미리보기와 상세 버튼을 준다`() {
        val preview = Preview("https://a.b", 2, listOf(ExtractedItem("첫째", "https://a.b/1")))
        `when`(registrationService.register(RegisterCrawl(1, "gpu", "https://a.b", "div.price", SelectorType.XPATH, "1h", NotifyMode.CHANGED, FetchMethod.BROWSER))).thenReturn(RegisteredCrawl(crawl, preview))
        `when`(registrationService.register(RegisterCrawl(1, "gpu", "https://a.b", "div a"))).thenReturn(RegisteredCrawl(crawl, preview))

        val added = reply("/cr add gpu https://a.b div.price -xpath -cron 1h -mode changed -fetch browser")
        assertThat(added.text).isEqualTo(
            "✅ 등록 완료다옹 (#3 gpu, 10분마다)\n지금 보이는 항목은 기준값으로 저장했다옹. 다음 실행: 12-22 15:00\n\n" +
                "항목 2개 (앞 1개)\n1. 첫째\n   https://a.b/1\n\n필터 추가: /cr filter 3 add contains 키워드",
        )
        assertThat(added.callbacks()).containsExactly(listOf("/cr off 3", "/cr run 3"), listOf("/cr history 3", "/cr del 3"), listOf("/cr list"))
        assertThat(reply("/cr add gpu https://a.b div a").text).startsWith("✅ 등록 완료다옹")
    }

    @Test
    fun `목록은 한 줄씩, 버튼은 둘씩 묶는다`() {
        assertThat(reply("/cr list").text).startsWith("등록된 크롤이 없다옹\n/cr add 핫딜")

        val filtered = crawl.copy(id = 4, active = false, cron = "0 0 */2 * * *", fetchMethod = FetchMethod.BROWSER, filters = listOf(FilterView(1, FilterOp.CONTAINS, "a", FilterField.TEXT)))
        `when`(service.list(1)).thenReturn(listOf(crawl, filtered, crawl.copy(id = 5, cron = "0 0 * * * *")))

        val list = reply("/cr list")

        assertThat(list.text).isEqualTo("📋 크롤 3개\n\n🟢 #3 gpu · 10분마다\n⚪ #4 gpu · 2시간마다 · 브라우저 · 필터 1\n🟢 #5 gpu · 1시간마다")
        assertThat(list.callbacks()).containsExactly(listOf("/cr show 3", "/cr show 4"), listOf("/cr show 5"))
        assertThat(list.labels()).containsExactly(listOf("🟢 gpu", "⚪ gpu"), listOf("🟢 gpu"))
    }

    @Test
    fun `필터는 보기 · 더하기 · 빼기, 모르는 말이면 사용법`() {
        val usage = "/crawl filter <id> add <contains|not_contains|equals|not_equals|starts_with|ends_with|regex> <값> [-field url]\n/crawl filter <id> del <번호>"
        `when`(service.get(1, 3)).thenReturn(crawl)
        `when`(service.addFilter(1, 3, FilterOp.CONTAINS, "특가 세일", FilterField.URL)).thenReturn(crawl.copy(name = "더함"))
        `when`(service.addFilter(1, 3, FilterOp.REGEX, "a+", FilterField.TEXT)).thenReturn(crawl.copy(name = "정규식"))
        `when`(service.removeFilter(1, 3, 2)).thenReturn(crawl.copy(name = "뺌"))

        assertThat(reply("/cr filter 3").text).contains("#3 gpu")
        assertThat(reply("/cr f 3 LIST").text).contains("#3 gpu")
        assertThat(reply("/cr filter 3 add has 특가 세일 -field url").text).contains("#3 더함")
        assertThat(reply("/cr filter 3 a re a+").text).contains("#3 정규식")
        assertThat(reply("/cr filter 3 rm 2").text).contains("#3 뺌")
        assertThat(reply("/cr filter 3 del 둘").text).isEqualTo(usage)
        assertThat(reply("/cr filter 3 몰라").text).isEqualTo(usage)
        assertThat(reply("/cr filter").text).isEqualTo(usage)
    }

    @Test
    fun `값 추이 켜기 · 끄기와 보기`() {
        val usage = "/crawl track <id> <on|off>\n켜면 실행할 때마다 필터를 통과한 첫 항목의 숫자(가격 등)를 저장한다옹"
        `when`(valueService.changeTrackValue(1, 3, true)).thenReturn(TrackResult(crawl, ValueView(at, BigDecimal("1234.5"), "1,234.5원")))
        `when`(valueService.changeTrackValue(1, 3, false)).thenReturn(TrackResult(crawl, null))
        `when`(service.get(1, 3)).thenReturn(crawl)

        assertThat(reply("/cr track 3 ON").text).startsWith("📈 값 추이 저장을 켰다옹\n지금 값: 1,234.5 (원문: 1,234.5원)\n엉뚱한").contains("\n\n🟢 켜짐  #3 gpu")
        assertThat(reply("/cr track 3 off").text).startsWith("값 추이 저장을 껐다옹. 쌓인 값은 남겨 둔다옹\n\n🟢")
        assertThat(reply("/cr track 3 maybe").text).isEqualTo(usage)
        assertThat(reply("/cr track 3").text).isEqualTo(usage)

        assertThat(reply("/cr values 3").text).isEqualTo("📈 #3 gpu 값 추이 (저장 꺼짐)\n아직 저장된 값이 없다옹. 켜기: /cr track 3 on")
        `when`(valueService.values(1, 3)).thenReturn(listOf(ValueView(at, BigDecimal("10"), "10"), ValueView(at.plusDays(1), null, "품절")))
        assertThat(reply("/cr v 3").text).isEqualTo("📈 #3 gpu 값 추이 (저장 꺼짐)\n최저 10 · 최고 10 (12-22 15:00 부터 2번)\n12-23 15:00  숫자 없음: 품절\n12-22 15:00  10")
    }

    @Test
    fun `가져오기 방법 · 실행 · 기록 · 삭제`() {
        val fetchUsage = "/crawl fetch <id> <http|browser>\nhttp: 기본. HTML 만 받는다\nbrowser: 브라우저로 열어서 JS 가 그린 내용까지 받는다 (느림)"
        `when`(service.changeFetchMethod(1, 3, FetchMethod.BROWSER)).thenReturn(crawl.copy(fetchMethod = FetchMethod.BROWSER))
        assertThat(reply("/cr fetch 3 chrome").text).startsWith("🔄 가져오는 방법: 브라우저\n지금 보이는 항목을 기준값으로 다시 잡았다옹\n\n🟢")
        assertThat(reply("/cr fetch 3").text).isEqualTo(fetchUsage)

        `when`(service.runNow(1, 3)).thenReturn(CrawlRunResult(CrawlStatus.SUCCESS, 5, 3, 1, value = BigDecimal("9900")))
        assertThat(reply("/cr run 3").text).isEqualTo("🚀 실행 완료다옹\n항목 5개 · 필터 통과 3개 · 알림 1개\n값: 9,900")
        val failure = CrawlRunResult(CrawlStatus.entries.first { it != CrawlStatus.SUCCESS }, error = "timeout", disabled = true)
        `when`(service.runNow(1, 3)).thenReturn(failure)
        assertThat(reply("/cr run 3").text).isEqualTo("❌ 실행 실패다옹: timeout\n연속 실패로 크롤을 껐다옹")

        `when`(service.get(1, 3)).thenReturn(crawl)
        assertThat(reply("/cr history 3").text).isEqualTo("🧾 #3 gpu 최근 실행\n아직 실행 기록이 없다옹")
        `when`(service.history(1, 3)).thenReturn(listOf(HistoryView(at, CrawlStatus.SUCCESS, 12, 5, 1, null), HistoryView(at, failure.status, 9, 0, 0, "timeout")))
        assertThat(reply("/cr log 3").text).isEqualTo("🧾 #3 gpu 최근 실행\n12-22 15:00 ✅ 항목 5 · 알림 1 (12ms)\n12-22 15:00 ❌ timeout")

        val asked = reply("/cr del 3")
        assertThat(asked.text).isEqualTo("정말 #3 gpu 을(를) 삭제할까옹? 기록과 이미 본 항목도 함께 지워진다옹")
        assertThat(asked.callbacks()).containsExactly(listOf("/cr del 3 -y", "/cr show 3"))
        assertThat(asked.labels()).containsExactly(listOf("🗑 삭제", "취소"))
        `when`(service.delete(1, 3)).thenReturn("gpu")
        val deleted = reply("/cr del 3 -y")
        assertThat(deleted.text).isEqualTo("🗑 gpu 삭제했다옹")
        verify(service).delete(1, 3)

        val toDetail = listOf("/cr run 3", "/cr history 3", "/cr values 3").map { reply(it).buttons }
        assertThat(toDetail).containsOnly(listOf(listOf(Button("◀️ 상세", "/cr show 3"))))
        assertThat(listOf(deleted.buttons, reply("/cr").buttons)).containsOnly(listOf(listOf(Button("📋 목록", "/cr list"))))
    }
}
