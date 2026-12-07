package com.nokchax.toy.common.logging

import org.slf4j.MDC
import java.util.UUID

/**
 * 로그에 붙일 MDC 필드 이름. 파일 로그(ECS JSON)에 필드로 들어가서 Kibana 에서 `transactionId: 6` 처럼 거른다.
 * 앱이 달라도 같은 이름을 써야 한 결제의 로그를 이어 볼 수 있다.
 */
object LogFields {
    const val JOB = "job"
    const val RUN_ID = "runId"
    const val REQUEST_ID = "requestId"
    const val CHAT_ID = "chatId"
    const val UPDATE_ID = "updateId"
    const val COMMAND = "command"
    const val TOOL = "tool"
    const val RAW_MESSAGE_ID = "rawMessageId"
    const val TRANSACTION_ID = "transactionId"
    const val QUESTION_ID = "questionId"
    const val NOTIFICATION_ID = "notificationId"
    const val CRAWL_ID = "crawlId"
    const val API_CALL_LOG_ID = "apiCallLogId"
}

/**
 * block 안에서 찍는 로그에 fields 를 붙인다. 값이 null 이면 붙이지 않는다.
 * 끝나면 원래 값으로 되돌려서, 안쪽에서 같은 이름을 덮어써도 바깥 로그에 새지 않는다.
 */
inline fun <T> withLogFields(vararg fields: Pair<String, Any?>, block: () -> T): T {
    val previous = fields.map { it.first to MDC.get(it.first) }
    fields.forEach { (key, value) -> if (value == null) MDC.remove(key) else MDC.put(key, value.toString()) }
    try {
        return block()
    } finally {
        previous.forEach { (key, value) -> if (value == null) MDC.remove(key) else MDC.put(key, value) }
    }
}

/** 스케줄 작업 한 번. job 이름과 실행마다 다른 runId 를 붙인다 */
inline fun <T> inJob(name: String, block: () -> T): T = withLogFields(LogFields.JOB to name, LogFields.RUN_ID to shortId(), block = block)

/** 로그를 묶는 짧은 id (runId · requestId) */
fun shortId(): String = UUID.randomUUID().toString().take(8)

/** 로그에 남기는 본문의 최대 크기 (요청 · 응답 · 도구 결과 각각). 한글 약 3,400자 */
const val MAX_LOG_BODY_BYTES = 10 * 1024

/** 본문을 [MAX_LOG_BODY_BYTES] 까지 자른다. 잘랐으면 원래 크기를 덧붙인다 */
fun clipForLog(bytes: ByteArray, total: Long = bytes.size.toLong()): String {
    val text = String(bytes, 0, minOf(bytes.size, MAX_LOG_BODY_BYTES), Charsets.UTF_8)
    val size = maxOf(total, bytes.size.toLong())
    return if (size > MAX_LOG_BODY_BYTES) "$text …(총 $size bytes 중 앞부분)" else text
}

/** System.nanoTime() 으로 잰 시작부터 지금까지 걸린 시간(ms) */
fun elapsedMs(startedNanos: Long): Long = (System.nanoTime() - startedNanos) / 1_000_000
