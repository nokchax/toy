package com.nokchax.toy.common.logging

import org.slf4j.MDC
import java.util.UUID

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

inline fun <T> withLogFields(vararg fields: Pair<String, Any?>, block: () -> T): T {
    val previous = fields.map { it.first to MDC.get(it.first) }
    fields.forEach { (key, value) -> if (value == null) MDC.remove(key) else MDC.put(key, value.toString()) }
    try {
        return block()
    } finally {
        previous.forEach { (key, value) -> if (value == null) MDC.remove(key) else MDC.put(key, value) }
    }
}

inline fun <T> inJob(name: String, block: () -> T): T = withLogFields(LogFields.JOB to name, LogFields.RUN_ID to shortId(), block = block)

fun shortId(): String = UUID.randomUUID().toString().take(8)

const val MAX_LOG_BODY_BYTES = 10 * 1024

fun clipForLog(bytes: ByteArray, total: Long = bytes.size.toLong()): String {
    val text = String(bytes, 0, minOf(bytes.size, MAX_LOG_BODY_BYTES), Charsets.UTF_8)
    val size = maxOf(total, bytes.size.toLong())
    return if (size > MAX_LOG_BODY_BYTES) "$text …(총 $size bytes 중 앞부분)" else text
}

fun elapsedMs(startedNanos: Long): Long = (System.nanoTime() - startedNanos) / 1_000_000
