package com.nokchax.toy.bot.handler

import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.common.domain.crawl.FilterField
import com.nokchax.toy.common.domain.crawl.FilterOp
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.crawl.service.CrawlService
import com.nokchax.toy.crawl.service.CrawlView

/** `/cr filter <id>` 뒤에 오는 말 */
enum class CrawlFilterAction(private val keywords: Set<String?>, private val apply: CrawlService.(request: BotRequest, id: Long) -> CrawlView) {
    SHOW(setOf(null, "list", "ls"), { request, id -> get(request.chatId, id) }),

    ADD(
        setOf("add", "a"),
        { request, id ->
            addFilter(
                chatId = request.chatId,
                id = id,
                op = FilterOp.from(request.arg(2, USAGE)),
                pattern = request.rest(3, USAGE),
                field = request.option("field")?.let { FilterField.from(it) } ?: FilterField.TEXT,
            )
        },
    ),

    DELETE(
        setOf("del", "delete", "rm", "d"),
        { request, id -> removeFilter(request.chatId, id, request.arg(2, USAGE).toIntOrNull() ?: botError(USAGE)) },
    ),
    ;

    fun run(crawlService: CrawlService, request: BotRequest, id: Long): CrawlView = crawlService.apply(request, id)

    companion object {
        val USAGE = "/crawl filter <id> add <${FilterOp.entries.joinToString("|") { it.keyword }}> <값> [-field url]\n/crawl filter <id> del <번호>"

        fun from(keyword: String?): CrawlFilterAction = entries.firstOrNull { keyword?.lowercase() in it.keywords } ?: botError(USAGE)
    }
}
