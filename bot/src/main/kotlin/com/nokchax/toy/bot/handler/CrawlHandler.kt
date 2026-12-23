package com.nokchax.toy.bot.handler

import com.nokchax.toy.bot.command.*
import com.nokchax.toy.bot.handler.CrawlFormats.humanCron
import com.nokchax.toy.bot.handler.CrawlFormats.short
import com.nokchax.toy.common.domain.crawl.FetchMethod
import com.nokchax.toy.common.domain.crawl.NotifyMode
import com.nokchax.toy.common.domain.crawl.SelectorType
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.crawl.service.CrawlRegistrationService
import com.nokchax.toy.crawl.service.CrawlService
import com.nokchax.toy.crawl.service.CrawlValueService
import com.nokchax.toy.crawl.service.CrawlView
import com.nokchax.toy.crawl.service.RegisterCrawl
import org.springframework.stereotype.Component

@Component
@BotCommand("crawl", aliases = ["cr"], description = "페이지 크롤 관리")
class CrawlHandler(
    private val crawlService: CrawlService,
    private val registrationService: CrawlRegistrationService,
    private val valueService: CrawlValueService,
) : CommandHandler {

    @SubCommand("")
    fun usage() = TextResponse(USAGE, LIST_BUTTONS)

    @SubCommand("test", aliases = ["t"], usage = TEST_USAGE, description = "저장하지 않고 미리보기")
    fun test(request: BotRequest): String {
        val preview = registrationService.preview(request.arg(0, TEST_USAGE), request.rest(1, TEST_USAGE), request.selectorType(), request.fetchMethod())
        return "🔍 미리보기\n${CrawlFormats.preview(preview)}"
    }

    @SubCommand("add", aliases = ["a"], usage = ADD_USAGE, description = "크롤 등록")
    fun add(request: BotRequest): TextResponse {
        val (crawl, preview) = registrationService.register(
            RegisterCrawl(
                chatId = request.chatId,
                name = request.arg(0, ADD_USAGE),
                url = request.arg(1, ADD_USAGE),
                selector = request.rest(2, ADD_USAGE),
                selectorType = request.selectorType(),
                cron = request.option("cron") ?: RegisterCrawl.DEFAULT_CRON,
                notifyMode = request.option("mode")?.let { NotifyMode.from(it) } ?: NotifyMode.NEW_ITEMS,
                fetchMethod = request.fetchMethod(),
            ),
        )

        return TextResponse(
            "✅ 등록 완료다옹 (#${crawl.id} ${crawl.name}, ${crawl.cron.humanCron()})\n" +
                "지금 보이는 항목은 기준값으로 저장했다옹. 다음 실행: ${crawl.nextRunAt.short()}\n\n" +
                CrawlFormats.preview(preview) +
                "\n\n필터 추가: /cr filter ${crawl.id} add contains 키워드",
            detailButtons(crawl),
        )
    }

    @SubCommand("list", aliases = ["ls", "l"], usage = "/crawl list", description = "목록")
    fun list(request: BotRequest): TextResponse {
        val crawls = crawlService.list(request.chatId)
        if (crawls.isEmpty()) return TextResponse("등록된 크롤이 없다옹\n$ADD_HINT")

        return TextResponse(
            "📋 크롤 ${crawls.size}개\n\n" + crawls.joinToString("\n") { CrawlFormats.summary(it) },
            crawls.map { Button("${CrawlFormats.dot(it)} ${it.name}", "/cr show ${it.id}") }.chunked(2),
        )
    }

    @SubCommand("show", aliases = ["s"], usage = SHOW_USAGE, description = "상세")
    fun show(request: BotRequest) = detail(crawlService.get(request.chatId, request.id(SHOW_USAGE)))

    @SubCommand("on", usage = ON_USAGE, description = "켜기")
    fun on(request: BotRequest) = detail(crawlService.setActive(request.chatId, request.id(ON_USAGE), true))

    @SubCommand("off", usage = OFF_USAGE, description = "끄기")
    fun off(request: BotRequest) = detail(crawlService.setActive(request.chatId, request.id(OFF_USAGE), false))

    @SubCommand("run", aliases = ["r"], usage = RUN_USAGE, description = "지금 실행")
    fun run(request: BotRequest): TextResponse {
        val id = request.id(RUN_USAGE)
        val result = crawlService.runNow(request.chatId, id)
        return TextResponse(CrawlFormats.run(result), backButtons(id))
    }

    @SubCommand("cron", usage = CRON_USAGE, description = "주기 변경")
    fun cron(request: BotRequest): TextResponse = detail(crawlService.changeCron(request.chatId, request.id(CRON_USAGE), request.rest(1, CRON_USAGE)))

    @SubCommand("mode", usage = MODE_USAGE, description = "알림 모드 변경")
    fun mode(request: BotRequest): TextResponse = detail(crawlService.changeMode(request.chatId, request.id(MODE_USAGE), NotifyMode.from(request.arg(1, MODE_USAGE))))

    @SubCommand("fetch", usage = FETCH_USAGE, description = "가져오는 방법 변경")
    fun fetch(request: BotRequest): TextResponse {
        val crawl = crawlService.changeFetchMethod(request.chatId, request.id(FETCH_HELP), FetchMethod.from(request.arg(1, FETCH_HELP)))
        return detail(crawl, "🔄 가져오는 방법: ${crawl.fetchMethod.description}\n지금 보이는 항목을 기준값으로 다시 잡았다옹")
    }

    @SubCommand("track", usage = TRACK_USAGE, description = "값 추이 저장 켜기/끄기")
    fun track(request: BotRequest): TextResponse {
        val id = request.id(TRACK_HELP)
        return when (request.arg(1, TRACK_HELP).lowercase()) {
            "on" -> startTracking(request.chatId, id)
            "off" -> stopTracking(request.chatId, id)
            else -> botError(TRACK_HELP)
        }
    }

    @SubCommand("values", aliases = ["value", "v"], usage = VALUES_USAGE, description = "최근 값 추이")
    fun values(request: BotRequest): TextResponse {
        val id = request.id(VALUES_USAGE)
        val crawl = crawlService.get(request.chatId, id)
        return TextResponse(
            CrawlFormats.values(crawl, valueService.values(request.chatId, id)),
            backButtons(id),
        )
    }

    @SubCommand(
        "filter",
        aliases = ["f"],
        usage = "/crawl filter <id> add <조건> <값> [-field url] | del <번호>",
        description = "필터 관리",
    )
    fun filter(request: BotRequest): TextResponse {
        val id = request.id(CrawlFilterAction.USAGE)
        return detail(CrawlFilterAction.from(request.arg(1)).run(crawlService, request, id))
    }

    @SubCommand("history", aliases = ["hist", "log"], usage = HISTORY_USAGE, description = "최근 실행 기록")
    fun history(request: BotRequest): TextResponse {
        val id = request.id(HISTORY_USAGE)
        val crawl = crawlService.get(request.chatId, id)
        return TextResponse(
            CrawlFormats.history(crawl, crawlService.history(request.chatId, id)),
            backButtons(id),
        )
    }

    @SubCommand("del", aliases = ["delete", "rm"], usage = DELETE_USAGE, description = "삭제")
    fun delete(request: BotRequest): TextResponse {
        val id = request.id(DELETE_USAGE)
        if (!request.hasOption("y")) return deleteConfirm(crawlService.get(request.chatId, id))
        val name = crawlService.delete(request.chatId, id)
        return TextResponse("🗑 $name 삭제했다옹", LIST_BUTTONS)
    }

    private fun startTracking(chatId: Long, id: Long): TextResponse {
        val result = valueService.changeTrackValue(chatId, id, true)
        return detail(result.crawl, "📈 값 추이 저장을 켰다옹\n${CrawlFormats.trackStarted(result.value!!)}")
    }

    private fun stopTracking(chatId: Long, id: Long): TextResponse {
        val result = valueService.changeTrackValue(chatId, id, false)
        return detail(result.crawl, "값 추이 저장을 껐다옹. 쌓인 값은 남겨 둔다옹")
    }

    private fun deleteConfirm(crawl: CrawlView) = TextResponse(
        "정말 #${crawl.id} ${crawl.name} 을(를) 삭제할까옹? 기록과 이미 본 항목도 함께 지워진다옹",
        buttons(listOf(Button("🗑 삭제", "/cr del ${crawl.id} -y"), Button("취소", "/cr show ${crawl.id}"))),
    )

    private fun detail(crawl: CrawlView, message: String? = null) = TextResponse(listOfNotNull(message, CrawlFormats.detail(crawl)).joinToString("\n\n"), detailButtons(crawl))

    private fun backButtons(id: Long) = buttons(listOf(Button("◀️ 상세", "/cr show $id")))

    private fun detailButtons(crawl: CrawlView) = buttons(
        listOf(
            if (crawl.active) Button("⏸ 끄기", "/cr off ${crawl.id}") else Button("▶️ 켜기", "/cr on ${crawl.id}"),
            Button("🚀 지금 실행", "/cr run ${crawl.id}"),
        ),
        listOf(
            Button("🧾 기록", "/cr history ${crawl.id}"),
            Button("🗑 삭제", "/cr del ${crawl.id}"),
        ),
        listOfNotNull(
            if (crawl.trackValue) Button("📈 값 추이", "/cr values ${crawl.id}") else null,
            Button("📋 목록", "/cr list"),
        ),
    )

    private fun BotRequest.id(usage: String): Long = longArg(0, usage)

    private fun BotRequest.selectorType() = if (hasOption("xpath")) SelectorType.XPATH else SelectorType.CSS

    private fun BotRequest.fetchMethod() = option("fetch")?.let { FetchMethod.from(it) } ?: FetchMethod.HTTP

    companion object {
        private const val TEST_USAGE = "/crawl test <url> <selector> [-xpath] [-fetch http|browser]"
        private const val ADD_USAGE = "/crawl add <이름> <url> <selector> [-cron 10m] [-mode new|changed|always] [-xpath] [-fetch http|browser]"
        private const val MODE_USAGE = "/crawl mode <id> <new|changed|always>"
        private const val CRON_USAGE = "/crawl cron <id> <10m | 1h | cron식 \"*/10 * * * *\">"
        private const val SHOW_USAGE = "/crawl show <id>"
        private const val ON_USAGE = "/crawl on <id>"
        private const val OFF_USAGE = "/crawl off <id>"
        private const val RUN_USAGE = "/crawl run <id>"
        private const val FETCH_USAGE = "/crawl fetch <id> <http|browser>"
        private const val TRACK_USAGE = "/crawl track <id> <on|off>"
        private const val VALUES_USAGE = "/crawl values <id>"
        private const val HISTORY_USAGE = "/crawl history <id>"
        private const val DELETE_USAGE = "/crawl del <id>"
        private const val FETCH_HELP = "$FETCH_USAGE\nhttp: 기본. HTML 만 받는다\nbrowser: 브라우저로 열어서 JS 가 그린 내용까지 받는다 (느림)"
        private const val TRACK_HELP = "$TRACK_USAGE\n켜면 실행할 때마다 필터를 통과한 첫 항목의 숫자(가격 등)를 저장한다옹"
        private val LIST_BUTTONS = buttons(listOf(Button("📋 목록", "/cr list")))
        private const val ADD_HINT = "/cr add 핫딜 https://example.com/board \"ul.list li a\" -cron 10m"

        private val USAGE = """
            🕷 크롤 명령어 (/crawl, 줄여서 /cr)

            미리보기  /cr test <url> <selector> [-fetch browser]
            등록      /cr add <이름> <url> <selector> [-cron 10m] [-mode new] [-fetch browser]
            목록      /cr list
            상세      /cr show <id>
            필터      /cr filter <id> add contains 특가
                      /cr filter <id> del <번호>
            주기      /cr cron <id> 30m
            모드      /cr mode <id> new|changed|always
            가져오기  /cr fetch <id> http|browser
            값 추이   /cr track <id> on|off · /cr values <id>
            켜기/끄기 /cr on|off <id>
            실행      /cr run <id>
            기록      /cr history <id>
            삭제      /cr del <id>

            가져오기는 기본 http. JS 로 내용을 그리는 페이지만 browser 로 한다옹.
            값 추이를 켜면 실행할 때마다 첫 항목의 숫자(가격 등)를 저장한다옹. 그래프는 웹 페이지에서.
            selector 에 공백이 있으면 따옴표로 감싸도 되고 그냥 이어 적어도 된다옹.
            예) $ADD_HINT
        """.trimIndent()
    }
}
