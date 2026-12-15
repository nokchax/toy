package com.nokchax.toy.common.domain.notification

import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.clients.producer.ProducerRecord
import java.time.ZonedDateTime

/** 텔레그램으로 보낼 알림 한 건. kafka 레코드에는 key 에 chatId, value 에 본문, 헤더에 crawlId 를 싣는다. */
data class Notification(val chatId: Long, val body: String, val crawlId: Long? = null) {

    fun toRecord() = ProducerRecord(TOPIC, chatId.toString(), body).apply {
        crawlId?.let { headers().add(CRAWL_ID, it.toString().toByteArray()) }
    }

    fun toMessage(now: ZonedDateTime) = NotificationMessage(chatId, body, crawlId, now)

    companion object {
        const val TOPIC = "toy.notifications"
        const val KAFKA_ENABLED = "#{'\${spring.kafka.bootstrap-servers:}' != ''}"
        private const val CRAWL_ID = "crawlId"

        /** key 가 없는 레코드(예전 버전이 보낸 앱 이름 신호)는 알림이 아니라서 null 이다. */
        fun from(record: ConsumerRecord<String, String>): Notification? {
            val chatId = record.key()?.toLongOrNull() ?: return null
            return Notification(chatId, record.value(), record.headers().lastHeader(CRAWL_ID)?.value()?.decodeToString()?.toLong())
        }
    }
}
