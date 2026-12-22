package com.nokchax.toy.api.logs

import com.nokchax.toy.api.config.ApiProperties
import com.nokchax.toy.common.exception.botError
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException

@Service
class LogSearchService(
    private val api: OpenSearchApi,
    private val properties: ApiProperties,
) {
    fun search(condition: LogCondition): LogSearchResult {
        if (properties.logsUrl.isBlank()) botError("로그 저장소(OpenSearch) 주소가 없다옹 (TOY_LOGS_OPENSEARCH_URL)")
        val response = request(LogQuery.of(condition))
        return LogSearchResult.of(response.hits, condition)
    }

    private fun request(query: Map<String, Any?>): SearchResponse = try {
        api.search(INDEX, query)
    } catch (e: RestClientResponseException) {
        botError("로그 검색 실패 (${e.statusCode.value()}): ${e.responseBodyAsString.take(MAX_ERROR_LENGTH)}")
    } catch (e: RestClientException) {
        botError("로그 저장소(OpenSearch)에 붙지 못했다옹: ${e.message}")
    }

    companion object {
        private const val INDEX = "toy-logs"
        private const val MAX_ERROR_LENGTH = 300
    }
}
