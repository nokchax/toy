package com.nokchax.toy.bot.telegram

import java.time.Duration

class SendException(
    message: String,
    val permanent: Boolean,
    val retryAfter: Duration? = null,
    val ignorable: Boolean = false,
    cause: Throwable? = null,
) : RuntimeException(message, cause)
