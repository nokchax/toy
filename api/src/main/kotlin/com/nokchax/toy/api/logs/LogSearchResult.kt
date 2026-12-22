package com.nokchax.toy.api.logs

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class LogSearchResult(
    val total: Long?,
    val shown: Int,
    val minutes: Long,
    val entries: List<LogEntry>,
) {
    companion object {
        fun of(hits: SearchResponse.Hits, condition: LogCondition): LogSearchResult {
            val oldestFirst = hits.hits.reversed().map { LogEntry.of(it.source, condition.textLimit) }
            return LogSearchResult(
                total = hits.total?.value,
                shown = oldestFirst.size,
                minutes = condition.searchMinutes,
                entries = oldestFirst,
            )
        }
    }
}

data class LogEntry(
    val time: String?,
    val app: String?,
    val level: String?,
    val logger: String?,
    val message: String?,
    val fields: Map<String, Any?>,
    val error: String?,
) {
    companion object {
        private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneId.of("Asia/Seoul"))

        private val HIDDEN = setOf("@timestamp", "message", "log.level", "log.logger", "service.name", "service.version", "ecs.version")
        private val HIDDEN_PREFIX = listOf("process.", "error.")

        fun of(source: Map<String, Any?>, limit: LogTextLimit): LogEntry {
            val log = flatten(source)
            return LogEntry(
                time = log.text("@timestamp")?.let { koreanTime(it) },
                app = log.text("service.name"),
                level = log.text("log.level"),
                logger = log.text("log.logger")?.substringAfterLast('.'),
                message = log.text("message"),
                fields = log.filterKeys { !hidden(it) }.mapValues { (_, value) -> limit.clipField(value) },
                error = (log.text("error.stack_trace") ?: log.text("error.message"))?.let { limit.clipStack(it) },
            )
        }

        private fun flatten(map: Map<*, *>, prefix: String = ""): Map<String, Any?> = buildMap {
            map.forEach { (key, value) ->
                if (value is Map<*, *>) putAll(flatten(value, "$prefix$key.")) else put("$prefix$key", value)
            }
        }

        private fun Map<String, Any?>.text(key: String): String? = this[key]?.toString()

        private fun koreanTime(timestamp: String): String = runCatching { TIME.format(Instant.parse(timestamp)) }.getOrDefault(timestamp)

        private fun hidden(key: String): Boolean = key in HIDDEN || HIDDEN_PREFIX.any { key.startsWith(it) }
    }
}
