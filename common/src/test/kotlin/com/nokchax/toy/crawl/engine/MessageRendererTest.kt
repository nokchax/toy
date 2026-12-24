package com.nokchax.toy.crawl.engine

import com.nokchax.toy.common.domain.crawl.NotifyMode
import com.nokchax.toy.common.domain.notification.NotificationMessage
import com.nokchax.toy.crawl.extract.ExtractedItem
import com.nokchax.toy.crawl.extract.snapshot
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class MessageRendererTest {

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "2,249,000원 | 2,204,000원 | -45,000 (-2.0%)",
            "0 2,249,000원 | 0 2,300,000원 | +51,000 (+2.3%)",
            "가격 1000 | 가격 1500 | +500 (+50.0%)",
            "재고 없음 | 재고 있음 | ",
            "1,000원 | 1,000원 | ",
        ],
    )
    fun `마지막 숫자의 변동폭`(before: String, after: String, expected: String?) {
        assertThat(MessageRenderer.delta(before, after)).isEqualTo(expected)
    }

    @Test
    fun `이전 결과가 없으면(예전 버전에서 등록) 현재 목록만 보여준다`() {
        val body = MessageRenderer.changed("t", null, listOf(ExtractedItem("새 값", null)), 10)

        assertThat(body).contains("결과가 바뀌었다옹", "새 값").doesNotContain("이전:")
    }

    @Test
    fun `순서만 바뀌면 그렇게 알려준다`() {
        val body = MessageRenderer.changed("t", listOf("a", "b"), listOf(ExtractedItem("b", null), ExtractedItem("a", null)), 10)

        assertThat(body).contains("순서나 링크가 바뀌었다옹")
    }

    @Test
    fun `스냅샷은 모든 항목을 한 줄씩 담고, 긴 항목은 줄인다`() {
        val items = (1..200).map { ExtractedItem("항목 $it " + "가".repeat(300), null) }

        val lines = items.snapshot().lines()

        assertThat(lines).hasSize(200).allSatisfy { assertThat(it).hasSize(200) }
        assertThat(lines.last()).startsWith("항목 200 ")
    }

    @Test
    fun `값이 하나면 이전 · 현재 · 변동을, 여럿이면 추가된 것과 사라진 것을 보여 준다`() {
        assertThat(MessageRenderer.changed("gpu", listOf("1,000원"), listOf(ExtractedItem("1,500원", "https://a.b/1")), 10))
            .isEqualTo("🔄 [gpu] 값이 바뀌었다옹\n\n이전: 1,000원\n현재: 1,500원\n변동: +500 (+50.0%)\nhttps://a.b/1")

        val current = listOf(ExtractedItem("b", null), ExtractedItem("c", "https://a.b/c"), ExtractedItem("d", null))
        assertThat(MessageRenderer.changed("t", listOf("a", "b", ""), current, 1))
            .isEqualTo("🔄 [t] 결과가 바뀌었다옹 (추가 2 · 사라짐 1)\n\n+ c\n  https://a.b/c\n…외 1개\n\n- a")
    }

    @Test
    fun `목록이 메시지 한도를 넘으면 들어가는 항목까지만 보여 주고, 빠진 수를 말한다`() {
        val items = (1..10).map { ExtractedItem("$it".padEnd(1000, '가'), null) }

        val body = MessageRenderer.items("t", NotifyMode.ALWAYS, items, 10)

        assertThat(body).isEqualTo("📋 [t] 10개\n" + items.take(4).joinToString("") { "\n• ${it.text}" } + "\n\n…외 6개")
    }

    @Test
    fun `추가된 것이 길어도 사라진 것과 빠진 수가 메시지 한도 안에 남는다`() {
        val added = (1..10).map { ExtractedItem("추가$it".padEnd(1000, '가'), null) }
        val removed = (1..12).map { "이전$it".padEnd(200, '나') }

        val body = MessageRenderer.changed("t", removed, added, 10)

        assertThat(body).hasSizeLessThanOrEqualTo(NotificationMessage.MAX_LENGTH)
            .startsWith("🔄 [t] 결과가 바뀌었다옹 (추가 10 · 사라짐 12)\n\n+ ${added[0].text}\n…외 9개\n\n- ${removed[0]}")
            .endsWith("\n- ${removed[9]}\n…외 2개")
    }

    @Test
    fun `사라진 것이 짧으면 남는 자리만큼 추가된 것을 더 보여 준다`() {
        val added = (1..10).map { ExtractedItem("추가$it".padEnd(1000, '가'), null) }

        val body = MessageRenderer.changed("t", listOf("이전"), added, 10)

        assertThat(body).isEqualTo("🔄 [t] 결과가 바뀌었다옹 (추가 10 · 사라짐 1)\n" + added.take(3).joinToString("") { "\n+ ${it.text}" } + "\n…외 7개\n\n- 이전")
    }

    @Test
    fun `항목 하나가 한도보다 길면 줄여서 보여 주고, 사라진 것도 남긴다`() {
        val body = MessageRenderer.changed("t", listOf("이전1", "이전2"), listOf(ExtractedItem("가".repeat(5000), null)), 10)

        assertThat(body).hasSizeLessThanOrEqualTo(NotificationMessage.MAX_LENGTH).contains("\n+ 가가", "가…\n").endsWith("\n\n- 이전1\n- 이전2")
    }

    @Test
    fun `알림 모드마다 제목이 다르고, 항목은 정한 수까지만 보여 준다`() {
        val items = listOf(ExtractedItem("a", "https://a.b/a"), ExtractedItem("b", null), ExtractedItem("c", null))

        assertThat(MessageRenderer.items("t", NotifyMode.NEW_ITEMS, items, 2)).isEqualTo("🔔 [t] 새 항목 3개\n\n• a\nhttps://a.b/a\n• b\n\n…외 1개")
        assertThat(MessageRenderer.items("t", NotifyMode.CHANGED, emptyList(), 2)).isEqualTo("🔄 [t] 결과가 바뀌었다옹 (0개)\n(조건에 맞는 항목 없음)")
        assertThat(MessageRenderer.items("t", NotifyMode.ALWAYS, items.take(1), 2)).isEqualTo("📋 [t] 1개\n\n• a\nhttps://a.b/a")
    }
}
