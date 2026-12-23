package com.nokchax.toy.api.mcp

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.crawl.service.CrawlRegistrationService
import com.nokchax.toy.crawl.service.CrawlService
import com.nokchax.toy.crawl.service.CrawlValueService
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.slf4j.LoggerFactory
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

class McpToolLogAspectTest {
    private val events = RecordingAppender()
    private val logger = LoggerFactory.getLogger(McpToolLogAspect::class.java) as Logger

    @BeforeEach
    fun attach() {
        events.start()
        logger.addAppender(events)
    }

    @AfterEach
    fun detach() {
        logger.detachAppender(events)
    }

    @Test
    fun `성공하면 도구 이름 · id 필드와 결과를 남긴다`() {
        proxy(SampleTools()).reask(7, "메모")

        val event = events.single()
        assertThat(event.message).isEqualTo("MCP 도구 성공")
        assertThat(event.level).isEqualTo(Level.INFO)
        assertThat(event.mdc).containsEntry("tool", "sample_reask").containsEntry("transactionId", "7").doesNotContainKey("note")
        assertThat(event.fields.keys).containsExactly("elapsedTime", "mcpResult")
        assertThat(event.fields["mcpResult"]).isEqualTo("\"다시 물음\"")
    }

    @Test
    fun `로그 검색 도구는 결과도 id 필드도 남기지 않는다`() {
        proxy(SampleTools()).appLogs(7)

        val event = events.single()
        assertThat(event.mdc).containsEntry("tool", "app_logs").doesNotContainKey("transactionId")
        assertThat(event.fields.keys).containsExactly("elapsedTime")
    }

    @Test
    fun `결과를 JSON 으로 못 바꿔도 도구는 성공한다`() {
        proxy(SampleTools()).unreadable()

        assertThat(events.single().fields["mcpResult"].toString()).startsWith("(JSON 으로 못 바꿈: ")
    }

    @Test
    fun `거절은 경고로 이유를, 예상 못 한 실패는 오류로 원인을 남기고 예외를 그대로 던진다`() {
        val tools = proxy(SampleTools())
        assertThatThrownBy { tools.rejected() }.isInstanceOf(BotException::class.java).hasMessage("안 된다옹")
        assertThatThrownBy { tools.broken() }.isInstanceOf(IllegalStateException::class.java).hasMessage("고장")

        val (rejected, failed) = events.recorded
        assertThat(rejected.message).isEqualTo("MCP 도구 거절")
        assertThat(rejected.level).isEqualTo(Level.WARN)
        assertThat(rejected.fields).containsEntry("mcpError", "안 된다옹").containsOnlyKeys("elapsedTime", "mcpError")
        assertThat(failed.message).isEqualTo("MCP 도구 실패")
        assertThat(failed.level).isEqualTo(Level.ERROR)
        assertThat(failed.cause).isEqualTo("고장")
        assertThat(failed.fields).containsOnlyKeys("elapsedTime")
    }

    @Test
    fun `크롤 도구의 id 는 crawlId 로 남기고, 다른 도구의 id 는 남기지 않는다`() {
        val crawlService = mock(CrawlService::class.java)
        `when`(crawlService.delete(100, 3)).thenReturn("환율")
        proxy(CrawlTools(crawlService, mock(CrawlRegistrationService::class.java), mock(CrawlValueService::class.java), Clock.systemUTC(), ToyProperties(ownerChatId = 100))).deleteCrawl(3)
        proxy(SampleTools()).byId(3)

        val (crawl, other) = events.recorded
        assertThat(crawl.mdc).containsEntry("crawlId", "3")
        assertThat(other.mdc).doesNotContainKeys("crawlId", "id")
    }

    private fun <T : Any> proxy(target: T): T = AspectJProxyFactory(target).apply {
        isProxyTargetClass = true
        addAspect(McpToolLogAspect(JsonMapper()))
    }.getProxy()

    open class SampleTools {
        @McpTool(name = "sample_reask")
        open fun reask(transactionId: Long, note: String): String = "다시 물음"

        @McpTool(name = "app_logs")
        open fun appLogs(transactionId: Long): String = "로그"

        @McpTool(name = "sample_unreadable")
        open fun unreadable(): Unreadable = Unreadable()

        @McpTool(name = "sample_rejected")
        open fun rejected(): String = botError("안 된다옹")

        @McpTool(name = "sample_broken")
        open fun broken(): String = error("고장")

        @McpTool(name = "sample_by_id")
        open fun byId(id: Long): String = "$id"
    }

    class Unreadable {
        val value: String get() = error("읽을 수 없음")
    }

    /** MDC 는 로그를 남긴 순간의 값이어야 해서 받자마자 꺼내 둔다 */
    private class RecordingAppender : AppenderBase<ILoggingEvent>() {
        val recorded = mutableListOf<Recorded>()

        fun single() = recorded.single()

        override fun append(event: ILoggingEvent) {
            recorded += Recorded(
                message = event.formattedMessage,
                level = event.level,
                mdc = event.mdcPropertyMap.toMap(),
                fields = event.keyValuePairs.orEmpty().associate { it.key to it.value },
                cause = event.throwableProxy?.message,
            )
        }
    }

    private data class Recorded(val message: String, val level: Level, val mdc: Map<String, String>, val fields: Map<String, Any?>, val cause: String?)
}
