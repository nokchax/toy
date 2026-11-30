package com.nokchax.toy.internal.mcp

import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.clipForLog
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.aspectj.lang.ProceedingJoinPoint
import org.aspectj.lang.annotation.Around
import org.aspectj.lang.annotation.Aspect
import org.aspectj.lang.reflect.MethodSignature
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper

/**
 * MCP 도구 호출마다 한 줄: 결과(성공 · 거절 · 실패)는 메시지, 도구 이름은 MDC tool,
 * 걸린 시간은 elapsedTime(ms), 돌려준 값(JSON, 앞부분만)은 mcpResult, 거절 이유는 mcpError 필드.
 * 인자는 요청 로그(RequestLogFilter 의 /mcp 요청 본문)에 있고, id 인자(transactionId 등)는 MDC 필드로도 붙인다.
 * MCP 응답은 SSE 라서 요청 로그에 응답 본문이 없어 여기서 남긴다.
 */
@Aspect
@Component
class McpToolLogAspect(
    private val jsonMapper: JsonMapper,
) {
    private val log = KotlinLogging.logger {}

    @Around("@annotation(org.springframework.ai.mcp.annotation.McpTool)")
    fun around(call: ProceedingJoinPoint): Any? {
        val signature = call.signature as MethodSignature
        val name = signature.method.getAnnotation(McpTool::class.java).name
        val ids = if (name in QUIET_TOOLS) emptyList() else signature.parameterNames.zip(call.args).mapNotNull { (param, value) -> idField(signature, param)?.let { it to value } }
        val started = System.nanoTime()
        return withLogFields(LogFields.TOOL to name, *ids.toTypedArray()) {
            try {
                call.proceed().also { result ->
                    log.atInfo {
                        message = "MCP 도구 성공"
                        payload = listOfNotNull(
                            "elapsedTime" to elapsedMs(started),
                            if (name in QUIET_TOOLS) null else "mcpResult" to resultText(result),
                        ).toMap()
                    }
                }
            } catch (e: BotException) {
                // 잘못된 인자 등 예상한 실패: 이유는 호출한 쪽이 받는다
                log.atWarn {
                    message = "MCP 도구 거절"
                    payload = mapOf("elapsedTime" to elapsedMs(started), "mcpError" to e.message)
                }
                throw e
            } catch (e: Exception) {
                log.atError {
                    message = "MCP 도구 실패"
                    cause = e
                    payload = mapOf("elapsedTime" to elapsedMs(started))
                }
                throw e
            }
        }
    }

    private fun resultText(result: Any?): String = runCatching { clipForLog(jsonMapper.writeValueAsBytes(result)) }.getOrElse { "(JSON 으로 못 바꿈: ${it.javaClass.simpleName})" }

    /** MDC 에 붙일 인자: 이름이 id 필드와 같은 것, 크롤 도구의 id (크롤 id) */
    private fun idField(signature: MethodSignature, param: String): String? = when {
        param in ID_FIELDS -> param
        param == "id" && signature.declaringType == CrawlTools::class.java -> LogFields.CRAWL_ID
        else -> null
    }

    private fun elapsedMs(started: Long) = (System.nanoTime() - started) / 1_000_000

    companion object {
        private val ID_FIELDS = setOf(LogFields.TRANSACTION_ID, LogFields.QUESTION_ID, LogFields.RAW_MESSAGE_ID, LogFields.CRAWL_ID)

        /** 로그 검색 도구: 결과가 로그라 다시 남기지 않고, 인자의 id 도 붙이지 않는다 (그 결제의 로그에 검색 기록이 섞이지 않게) */
        private val QUIET_TOOLS = setOf("app_logs")
    }
}
