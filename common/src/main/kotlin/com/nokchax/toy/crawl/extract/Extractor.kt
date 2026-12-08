package com.nokchax.toy.crawl.extract

import com.nokchax.toy.common.domain.crawl.Crawl
import com.nokchax.toy.common.domain.crawl.SelectorType
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.function.sha256
import com.nokchax.toy.crawl.config.CrawlProperties
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.select.Elements
import org.springframework.stereotype.Component

data class ExtractedItem(
    val text: String,
    val url: String?,
) {
    val identityHash: String = (url ?: text).sha256()

    val contentHash: String = "$text\n${url ?: ""}".sha256()
}

fun List<ExtractedItem>.resultHash(): String = joinToString("\n") { it.contentHash }.sha256()

fun List<ExtractedItem>.snapshot(maxLength: Int = Crawl.SNAPSHOT_LENGTH): String {
    val builder = StringBuilder()
    for (item in this) {
        val line = item.text.ellipsis(SNAPSHOT_LINE_LENGTH)
        if (builder.length + line.length + 1 > maxLength) break
        if (builder.isNotEmpty()) builder.append('\n')
        builder.append(line)
    }
    return builder.toString()
}

const val SNAPSHOT_LINE_LENGTH = 200

private const val HIDDEN = "[style~=(?i)display\\s*:\\s*none], [hidden]"

@Component
class Extractor(
    private val properties: CrawlProperties,
) {

    fun extract(html: String, baseUri: String, selector: String, type: SelectorType): List<ExtractedItem> {
        val document = Jsoup.parse(html, baseUri)

        return select(document, selector, type)
            .mapNotNull { it.toItem() }
            .distinctBy { it.identityHash }
            .take(properties.maxItems)
    }

    private fun select(root: Element, selector: String, type: SelectorType): Elements = try {
        when (type) {
            SelectorType.CSS -> root.select(selector)
            SelectorType.XPATH -> root.selectXpath(selector)
        }
    } catch (e: IllegalStateException) {
        // Selector.SelectorParseException 도 IllegalStateException 이다
        botError("selector 문법이 잘못됐다옹: ${e.message}")
    }

    private fun Element.toItem(): ExtractedItem? {
        val text = visibleText().ifBlank { attr("title").trim() }.ifBlank { attr("alt").trim() }
        val url = link()
        if (text.isBlank() && url == null) return null

        return ExtractedItem(text.ifBlank { url!! }.ellipsis(1024), url?.ellipsis(2048))
    }

    private fun Element.visibleText(): String {
        if (select(HIDDEN).isEmpty()) return text().trim()
        val copy = clone()
        copy.select(HIDDEN).remove()
        return copy.text().trim()
    }

    private fun Element.link(): String? {
        val anchor = closest("a[href]") ?: selectFirst("a[href]") ?: return null
        return anchor.absUrl("href").ifBlank { null }
    }
}
