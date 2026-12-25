package com.nokchax.toy

import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.CommandRegistry
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.bot.telegram.VerifyTelegramEndpoint
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationContext
import org.springframework.test.context.ActiveProfiles

@SpringBootTest
@ActiveProfiles("test")
class BotApplicationTest(
    @Autowired private val registry: CommandRegistry,
    @Autowired private val dispatcher: CommandDispatcher,
    @Autowired private val context: ApplicationContext,
) {

    @Test
    fun `verify 프로필이 없으면(운영) 가짜 텔레그램 업데이트 입구가 없다`() {
        assertThat(context.getBeanNamesForType(VerifyTelegramEndpoint::class.java)).isEmpty()
    }

    @Test
    fun `앱이 뜨고 명령어가 등록된다`() {
        assertThat(registry.commands.map { it.name }).containsExactly("calendar", "crawl", "habit", "help", "ledger", "todo")
        assertThat(registry.find("cr")?.name).isEqualTo("crawl")
    }

    @Test
    fun `허용된 채팅에서 crawl list 가 동작한다`() {
        val response = dispatcher.dispatch(BotRequest.parse("/cr list", chatId = 100)!!) as TextResponse

        assertThat(response.text).contains("등록된 크롤이 없다옹")
    }

    @Test
    fun `허용되지 않은 채팅은 무시한다`() {
        assertThat(dispatcher.dispatch(BotRequest.parse("/cr list", chatId = 999)!!)).isNull()
    }

    @Test
    fun `사용법이 틀리면 사용법을 알려준다`() {
        val response = dispatcher.dispatch(BotRequest.parse("/cr show abc", chatId = 100)!!) as TextResponse

        assertThat(response.text).isEqualTo("/crawl show <id>")
    }

    @Test
    fun `crawl cron 은 도움말과 오류에서 같은 사용법을 보인다`() {
        val usage = "/crawl cron <id> <10m | 1h | cron식 \"*/10 * * * *\">"
        val response = dispatcher.dispatch(BotRequest.parse("/cr cron", chatId = 100)!!) as TextResponse

        assertThat(response.text).isEqualTo(usage)
        assertThat(registry.find("crawl")!!.usage()).contains("\n$usage")
    }

    @Test
    fun `가계부 도움말은 기본 명령으로 시작하고 하위 명령을 모두 보인다`() {
        val lines = registry.find("lg")!!.usage().lines()

        assertThat(lines.take(2)).containsExactly("/ledger — 가계부", "/ledger")
        assertThat(lines.drop(2)).containsExactlyInAnyOrder(
            "/ledger sum",
            "/ledger month [last|2026-11|11]",
            "/ledger list [일수]",
            "/ledger cat [add|del <대분류> [소분류]]",
            "/ledger pick <질문 id> <번호>",
            "/ledger skip <질문 id>",
            "/ledger never <질문 id>",
            "/ledger recat <결제 id> [대분류 번호]",
            "/ledger setcat <결제 id> <번호>",
            "/ledger edit <결제 id> 가게|수단 <값> (예: /lg edit 11 가게 풍덕천주유소, /lg edit 11 수단 현금)",
            "/ledger items <결제 id>",
            "/ledger del <결제 id>",
            "/ledger delok <결제 id>",
            "/ledger undel <원문 id>",
            "/ledger add <글>",
            "/ledger cancel <결제 id>",
            "/ledger uncancel <결제 id>",
            "/ledger reask <결제 id>",
            "/ledger q [ASKED|ANSWERED|SKIPPED|WAITING|CANCELED]",
            "/ledger raw [FAILED|IGNORED|PARSED|PENDING|DISMISSED]",
            "/ledger wd [add <받는쪽> <분류> [-name 이름] | rm <받는쪽>] (예: /lg wd add 홍길동 주거/통신 > 월세 -name 월세)",
            "/ledger rawadd [-at \"12-03 06:00\"] [-app 앱] <알림 내용> (예: /lg rawadd -at \"12-03 06:00\" -app SOL 출금 50,000원 입출금(1234))",
            "/ledger tag [이름 [기간]|add|rm|del]",
            "/ledger tpl [del <템플릿 id>]",
            "/ledger tplok <초안 id>",
            "/ledger tplno <초안 id>",
            "/ledger filter [SENDER|SENDER_EXCLUDE [앱,앱...]] (앱을 비우면 그 필터를 지운다)",
            "/ledger agentok <확인 id>",
            "/ledger agentno <확인 id>",
        )
    }

    @Test
    fun `가계부 하위 명령의 별칭`() {
        val aliases = registry.find("ledger")!!.subCommands.filter { it.aliases.isNotEmpty() }.associate { it.name to it.aliases }

        assertThat(aliases).isEqualTo(
            mapOf(
                "sum" to listOf("s", "summary"),
                "month" to listOf("m"),
                "list" to listOf("ls", "l"),
                "cat" to listOf("category"),
                "edit" to listOf("e"),
                "del" to listOf("delete", "rm"),
                "add" to listOf("a"),
                "q" to listOf("questions"),
                "wd" to listOf("withdraw"),
                "tag" to listOf("t"),
                "tpl" to listOf("template"),
            ),
        )
    }
}
