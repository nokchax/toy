package com.nokchax.toy.internal.api

import com.nokchax.toy.common.exception.BotException
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestControllerAdvice

@RestControllerAdvice(basePackageClasses = [ApiErrorAdvice::class])
class ApiErrorAdvice {
    @ExceptionHandler(BotException::class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun badRequest(e: BotException): Map<String, String?> = mapOf("error" to e.message)
}
