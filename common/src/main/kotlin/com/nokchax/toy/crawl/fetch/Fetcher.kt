package com.nokchax.toy.crawl.fetch

import com.nokchax.toy.common.domain.crawl.FetchMethod
import com.nokchax.toy.common.domain.crawl.SelectorType
import org.springframework.stereotype.Component

data class FetchedPage(
    val finalUrl: String,
    val html: String,
)

data class WaitFor(
    val selector: String,
    val selectorType: SelectorType = SelectorType.CSS,
)

data class FetchRequest(
    val url: String,
    val method: FetchMethod = FetchMethod.HTTP,
    val waitFor: WaitFor? = null,
)

class FetchException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

interface Fetcher {
    fun fetch(request: FetchRequest): FetchedPage
}

@Component
class FetcherRouter(
    private val http: HttpFetcher,
    private val browser: BrowserFetcher,
) : Fetcher {
    override fun fetch(request: FetchRequest): FetchedPage = when (request.method) {
        FetchMethod.HTTP -> http.fetch(request.url)
        FetchMethod.BROWSER -> browser.fetch(request.url, request.waitFor)
    }
}
