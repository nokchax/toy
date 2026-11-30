package com.nokchax.toy.internal.logs

import com.fasterxml.jackson.annotation.JsonProperty
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.service.annotation.HttpExchange
import org.springframework.web.service.annotation.PostExchange

/** 앱 로그를 모아 둔 OpenSearch (compose 의 opensearch, logs 네트워크). 검색만 한다 */
@HttpExchange(contentType = "application/json", accept = ["application/json"])
interface OpenSearchApi {
    @PostExchange("/{index}/_search")
    fun search(@PathVariable index: String, @RequestBody body: Map<String, Any?>): SearchResponse
}

data class SearchResponse(val hits: Hits) {
    data class Hits(val total: Total?, val hits: List<Hit>)

    data class Total(val value: Long)

    data class Hit(@param:JsonProperty("_source") val source: Map<String, Any?>)
}
