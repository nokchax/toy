package com.nokchax.toy.crawl.engine

import com.nokchax.toy.common.domain.crawl.NotifyMode
import com.nokchax.toy.crawl.service.CrawlRegistrationService
import com.nokchax.toy.crawl.service.CrawlView
import com.nokchax.toy.crawl.service.RegisterCrawl

/** 글 목록 페이지. 위에 있는 글일수록 주소의 번호가 크다 */
fun board(vararg titles: String) = titles.withIndex().joinToString("", "<ul class=\"list\">", "</ul>") { (i, title) ->
    "<li><a href=\"/p/${titles.size - i}\">$title</a></li>"
}

/** [board] 페이지를 10분마다 보는 크롤을 등록한다 */
fun CrawlRegistrationService.registerBoard(chatId: Long, url: String, mode: NotifyMode = NotifyMode.NEW_ITEMS): CrawlView = register(RegisterCrawl(chatId, "핫딜", url, "ul.list li a", cron = "10m", notifyMode = mode)).crawl
