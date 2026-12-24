package com.nokchax.toy.crawl.service

import com.nokchax.toy.common.domain.crawl.*
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.now
import com.nokchax.toy.crawl.config.CrawlProperties
import com.nokchax.toy.crawl.extract.ExtractedItem
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.net.URI
import java.time.Clock

@Service
class CrawlRegistrationService(
    private val pageRepository: PageRepository,
    private val crawlRepository: CrawlRepository,
    private val itemRepository: CrawlItemRepository,
    private val pageReader: CrawlPageReader,
    private val transaction: TransactionTemplate,
    private val properties: CrawlProperties,
    private val clock: Clock,
) {
    fun preview(url: String, selector: String, selectorType: SelectorType = SelectorType.CSS, fetchMethod: FetchMethod = FetchMethod.HTTP): Preview {
        val validUrl = validateUrl(url)
        val items = pageReader.read(validUrl, selector, selectorType, fetchMethod)
        return preview(validUrl, items)
    }

    fun register(command: RegisterCrawl): RegisteredCrawl {
        val valid = validate(command)
        checkLimit(valid.chatId)

        val items = pageReader.read(valid.url, valid.selector, valid.selectorType, valid.fetchMethod)
        return RegisteredCrawl(save(valid, items), preview(valid.url, items))
    }

    private fun preview(url: String, items: List<ExtractedItem>) = Preview(url, items.size, items.take(properties.previewSize))

    private fun validate(command: RegisterCrawl): RegisterCrawl {
        val name = validateName(command.name)
        if (command.selector.length > MAX_SELECTOR_LENGTH) botError("selector 는 ${MAX_SELECTOR_LENGTH}자까지다옹")
        return command.copy(name = name, url = validateUrl(command.url), cron = CronSchedule.normalize(command.cron))
    }

    private fun validateName(text: String): String {
        val name = text.trim().ifBlank { botError("이름이 비어있다옹") }
        if (name.length > MAX_NAME_LENGTH) botError("이름은 ${MAX_NAME_LENGTH}자까지다옹")
        return name
    }

    private fun validateUrl(text: String): String {
        val url = text.trim()
        val uri = runCatching { URI(url) }.getOrNull()
        if (uri == null || uri.scheme !in SCHEMES || uri.host.isNullOrBlank()) {
            botError("http(s) 주소만 된다옹: $url")
        }
        if (url.length > MAX_URL_LENGTH) botError("url 이 너무 길다옹")
        return url
    }

    private fun checkLimit(chatId: Long) {
        if (crawlRepository.countByChatId(chatId) >= properties.maxCrawlsPerChat) botError("크롤은 ${properties.maxCrawlsPerChat}개까지 등록할 수 있다옹")
    }

    private fun save(command: RegisterCrawl, items: List<ExtractedItem>): CrawlView = transaction.execute {
        val page = pageRepository.findFirstByUrl(command.url) ?: pageRepository.save(Page(command.url))
        val crawl = crawlRepository.save(command.toCrawl(page))
        itemRepository.saveBaseline(crawl, items, clock.now())
        CrawlView.of(crawl)
    }

    private fun RegisterCrawl.toCrawl(page: Page) = Crawl(
        page = page,
        chatId = chatId,
        name = name,
        selector = selector,
        selectorType = selectorType,
        cron = cron,
        notifyMode = notifyMode,
        fetchMethod = fetchMethod,
    )

    companion object {
        private const val MAX_NAME_LENGTH = 64
        private const val MAX_SELECTOR_LENGTH = 512
        private const val MAX_URL_LENGTH = 2048
        private val SCHEMES = setOf("http", "https")
    }
}
