package com.nokchax.toy.internal.api

import com.nokchax.toy.common.exception.BotException
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestControllerAdvice

/** REST API(이 패키지의 컨트롤러)의 사용자 오류(입력 오류 · 없는 크롤 · 없는 결제 등)는 400 과 {"error": 이유} */
@RestControllerAdvice(basePackageClasses = [ApiErrorAdvice::class])
class ApiErrorAdvice {
    @ExceptionHandler(BotException::class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun badRequest(e: BotException): Map<String, String?> = mapOf("error" to e.message)
}
