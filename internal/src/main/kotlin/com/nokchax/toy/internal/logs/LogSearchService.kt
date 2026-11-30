package com.nokchax.toy.internal.logs

import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.internal.config.InternalProperties
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 앱 로그 검색 (OpenSearch 의 toy-logs). 앱 · 레벨 · 결제 id · 요청 id · 검색어 · 기간으로 거르고, 시간 순으로 돌려준다.
 * 앱 필드는 camelCase 한 단계 이름(requestBody 등)이고, ECS 가 겹쳐 넣은 필드는 "log.level" 처럼 점으로 펼친다.
 * 긴 글(본문 · 결과)은 full 이 아니면 앞부분만.
 */
@Service
class LogSearchService(
    private val api: OpenSearchApi,
    private val properties: InternalProperties,
) {
    fun search(condition: LogCondition): LogSearchResult {
        if (properties.logsUrl.isBlank()) botError("로그 저장소(OpenSearch) 주소가 없다옹 (TOY_LOGS_OPENSEARCH_URL)")
        val minutes = (condition.minutes ?: DEFAULT_MINUTES).coerceIn(1, MAX_MINUTES)
        val limit = (condition.limit ?: DEFAULT_LIMIT).coerceIn(1, MAX_LIMIT)

        val response = try {
            api.search(INDEX, query(condition, minutes, limit))
        } catch (e: RestClientResponseException) {
            botError("로그 검색 실패 (${e.statusCode.value()}): ${e.responseBodyAsString.take(300)}")
        } catch (e: RestClientException) {
            botError("로그 저장소(OpenSearch)에 붙지 못했다옹: ${e.message}")
        }

        val entries = response.hits.hits.map { entry(it.source, condition.full == true) }.reversed()
        return LogSearchResult(total = response.hits.total?.value, shown = entries.size, minutes = minutes, entries = entries)
    }

    companion object {
        const val INDEX = "toy-logs"
        private const val DEFAULT_MINUTES = 60L
        private const val MAX_MINUTES = 14 * 24 * 60L
        private const val DEFAULT_LIMIT = 50
        private const val MAX_LIMIT = 200
        private const val CLIP = 500
        private const val CLIP_STACK = 1500
        private val LEVELS = listOf("TRACE", "DEBUG", "INFO", "WARN", "ERROR")
        private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneId.of("Asia/Seoul"))

        /** 따로 보여 주는 필드와 쓸모없는 필드는 fields 에서 뺀다 */
        private val HIDDEN = setOf("@timestamp", "message", "log.level", "log.logger", "service.name", "service.version", "ecs.version")
        private val HIDDEN_PREFIX = listOf("process.", "error.")

        internal fun query(condition: LogCondition, minutes: Long, limit: Int): Map<String, Any?> {
            val filters = buildList {
                add(mapOf("range" to mapOf("@timestamp" to mapOf("gte" to "now-${minutes}m"))))
                condition.app?.trim()?.ifEmpty { null }?.let { add(mapOf("term" to mapOf("service.name" to appName(it)))) }
                condition.level?.trim()?.ifEmpty { null }?.let { add(mapOf("terms" to mapOf("log.level" to levelsFrom(it)))) }
                condition.transactionId?.let { add(mapOf("term" to mapOf("transactionId" to it.toString()))) }
                condition.requestId?.trim()?.ifEmpty { null }?.let { add(mapOf("term" to mapOf("requestId" to it))) }
            }
            val must = condition.query?.trim()?.ifEmpty { null }
                ?.let { listOf(mapOf("query_string" to mapOf("query" to it, "default_operator" to "AND", "lenient" to true))) }
                ?: emptyList()
            return mapOf(
                "size" to limit,
                "track_total_hits" to true,
                "sort" to listOf(mapOf("@timestamp" to "desc")),
                "query" to mapOf("bool" to mapOf("filter" to filters, "must" to must)),
            )
        }

        /** bot · toy-bot 모두 받는다 */
        internal fun appName(app: String): String = app.lowercase().let { if (it.startsWith("toy-")) it else "toy-$it" }

        /** 이 레벨 이상 (WARN → WARN, ERROR) */
        internal fun levelsFrom(level: String): List<String> {
            val index = LEVELS.indexOf(level.uppercase())
            if (index < 0) botError("레벨은 ${LEVELS.joinToString(" · ")} 중 하나다옹: $level")
            return LEVELS.drop(index)
        }

        internal fun entry(source: Map<String, Any?>, full: Boolean): LogEntry {
            val flat = flatten(source)
            val stack = flat["error.stack_trace"]?.toString() ?: flat["error.message"]?.toString()
            return LogEntry(
                time = flat["@timestamp"]?.toString()?.let { runCatching { TIME.format(Instant.parse(it)) }.getOrDefault(it) },
                app = flat["service.name"]?.toString(),
                level = flat["log.level"]?.toString(),
                logger = flat["log.logger"]?.toString()?.substringAfterLast('.'),
                message = flat["message"]?.toString(),
                fields = flat.filterKeys { key -> key !in HIDDEN && HIDDEN_PREFIX.none { key.startsWith(it) } }
                    .mapValues { (_, value) -> if (full || value !is String) value else clip(value, CLIP) },
                error = stack?.let { if (full) it else clip(it, CLIP_STACK) },
            )
        }

        private fun clip(text: String, max: Int) = if (text.length > max) "${text.take(max)} …(${text.length}자 중 앞부분. full=true 로 전부)" else text

        /** {"http":{"request":{"method":"GET"}}} → {"http.request.method":"GET"} */
        private fun flatten(map: Map<*, *>, prefix: String = ""): Map<String, Any?> = map.entries.flatMap { (key, value) ->
            val name = if (prefix.isEmpty()) key.toString() else "$prefix.$key"
            if (value is Map<*, *>) flatten(value, name).toList() else listOf(name to value)
        }.toMap()
    }
}

/** app_logs 조건. 모두 비우면 최근 60분 · 50줄 */
data class LogCondition(
    val app: String? = null,
    val level: String? = null,
    val transactionId: Long? = null,
    val requestId: String? = null,
    val query: String? = null,
    val minutes: Long? = null,
    val limit: Int? = null,
    val full: Boolean? = null,
)

data class LogSearchResult(
    /** 조건에 맞는 전체 줄 수 */
    val total: Long?,
    val shown: Int,
    val minutes: Long,
    /** 오래된 것부터 */
    val entries: List<LogEntry>,
)

data class LogEntry(
    /** 한국 시간 */
    val time: String?,
    val app: String?,
    val level: String?,
    val logger: String?,
    val message: String?,
    /** MDC(transactionId · requestId …) · 요청/응답 · 텔레그램 · MCP 결과 등, 점으로 펼친 이름 */
    val fields: Map<String, Any?>,
    /** 예외 스택 */
    val error: String?,
)
