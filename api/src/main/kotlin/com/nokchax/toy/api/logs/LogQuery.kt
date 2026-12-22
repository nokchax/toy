package com.nokchax.toy.api.logs

/** 검색 조건을 OpenSearch `_search` 본문으로 바꾼다 */
object LogQuery {
    private const val APP_PREFIX = "toy-"

    fun of(condition: LogCondition): Map<String, Any?> = mapOf(
        "size" to condition.maxLines,
        "track_total_hits" to true,
        "sort" to listOf(mapOf("@timestamp" to "desc")),
        "query" to mapOf("bool" to mapOf("filter" to filters(condition), "must" to textMatches(condition))),
    )

    private fun filters(condition: LogCondition): List<Map<String, Any>> = listOfNotNull(
        since(condition.searchMinutes),
        condition.app.trimmedOrNull()?.let { term("service.name", serviceName(it)) },
        condition.level.trimmedOrNull()?.let { terms("log.level", LogLevel.namesAtOrAbove(it)) },
        condition.transactionId?.let { term("transactionId", it.toString()) },
        condition.requestId.trimmedOrNull()?.let { term("requestId", it) },
    )

    private fun textMatches(condition: LogCondition): List<Map<String, Any>> = listOfNotNull(condition.query.trimmedOrNull()?.let { queryString(it) })

    private fun since(minutes: Long) = mapOf("range" to mapOf("@timestamp" to mapOf("gte" to "now-${minutes}m")))

    private fun term(field: String, value: String) = mapOf("term" to mapOf(field to value))

    private fun terms(field: String, values: List<String>) = mapOf("terms" to mapOf(field to values))

    private fun queryString(text: String) = mapOf("query_string" to mapOf("query" to text, "default_operator" to "AND", "lenient" to true))

    private fun serviceName(app: String): String = APP_PREFIX + app.lowercase().removePrefix(APP_PREFIX)

    private fun String?.trimmedOrNull(): String? = this?.trim()?.ifEmpty { null }
}
