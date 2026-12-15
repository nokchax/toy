package com.nokchax.toy.common.domain.notification

data object NotificationsEnqueued {
    const val TOPIC = "toy.notifications"
    const val KAFKA_ENABLED = "#{'\${spring.kafka.bootstrap-servers:}' != ''}"
}
