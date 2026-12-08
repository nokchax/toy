package com.nokchax.toy.common.exception

open class BotException(message: String) : RuntimeException(message)

fun botError(message: String): Nothing = throw BotException(message)
