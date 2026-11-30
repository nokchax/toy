package com.nokchax.toy.internal.mcp

import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.aspectj.lang.ProceedingJoinPoint
import org.aspectj.lang.annotation.Around
import org.aspectj.lang.annotation.Aspect
import org.aspectj.lang.reflect.MethodSignature
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.stereotype.Component

/**
 * MCP 도구 호출마다 한 줄: 도구 이름 · 결과 · 걸린 시간. 인자 중 id(transactionId 등)는 MDC 필드로 붙인다.
 * 다른 인자 값은 남기지 않는다 (품목 이름 같은 개인 내용).
 */
@Aspect
@Component
class McpToolLogAspect {
    private val log = KotlinLogging.logger {}

    @Around("@annotation(org.springframework.ai.mcp.annotation.McpTool)")
    fun around(call: ProceedingJoinPoint): Any? {
        val signature = call.signature as MethodSignature
        val name = signature.method.getAnnotation(McpTool::class.java).name
        val ids = signature.parameterNames.zip(call.args).mapNotNull { (param, value) -> idField(signature, param)?.let { it to value } }
        val started = System.nanoTime()
        return withLogFields(LogFields.TOOL to name, *ids.toTypedArray()) {
            try {
                call.proceed().also { log.info { "MCP 도구 $name 성공 (${elapsedMs(started)}ms)" } }
            } catch (e: BotException) {
                // 잘못된 인자 등 예상한 실패: 이유는 호출한 쪽이 받는다
                log.warn { "MCP 도구 $name 거절 (${elapsedMs(started)}ms): ${e.message}" }
                throw e
            } catch (e: Exception) {
                log.error(e) { "MCP 도구 $name 실패 (${elapsedMs(started)}ms)" }
                throw e
            }
        }
    }

    /** MDC 에 붙일 인자: 이름이 id 필드와 같은 것, 크롤 도구의 id (크롤 id) */
    private fun idField(signature: MethodSignature, param: String): String? = when {
        param in ID_FIELDS -> param
        param == "id" && signature.declaringType == CrawlTools::class.java -> LogFields.CRAWL_ID
        else -> null
    }

    private fun elapsedMs(started: Long) = (System.nanoTime() - started) / 1_000_000

    companion object {
        private val ID_FIELDS = setOf(LogFields.TRANSACTION_ID, LogFields.QUESTION_ID, LogFields.RAW_MESSAGE_ID, LogFields.CRAWL_ID)
    }
}
