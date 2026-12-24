package com.nokchax.toy.crawl

import com.nokchax.toy.crawl.fetch.FetchException
import com.nokchax.toy.crawl.fetch.FetchRequest
import com.nokchax.toy.crawl.fetch.FetchedPage
import com.nokchax.toy.crawl.fetch.Fetcher
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary

class FakeFetcher : Fetcher {
    private val pages = mutableMapOf<String, String>()
    private val failures = mutableMapOf<String, Exception>()
    val requests = mutableListOf<FetchRequest>()

    fun page(url: String, html: String) {
        failures.remove(url)
        pages[url] = html
    }

    fun fail(url: String, message: String) = fail(url, FetchException(message))

    fun fail(url: String, exception: Exception) {
        failures[url] = exception
    }

    override fun fetch(request: FetchRequest): FetchedPage {
        requests.add(request)
        val url = request.url
        failures[url]?.let { throw it }
        return FetchedPage(url, pages[url] ?: throw FetchException("HTTP 404"))
    }
}

@TestConfiguration
class FakeFetcherConfig {
    @Bean
    @Primary
    fun fakeFetcher() = FakeFetcher()
}
