package com.nokchax.toy.internal.mcp

import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.clipForLog
import com.nokchax.toy.common.logging.elapsedMs
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.aspectj.lang.ProceedingJoinPoint
import org.aspectj.lang.annotation.Around
import org.aspectj.lang.annotation.Aspect
import org.aspectj.lang.reflect.MethodSignature
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper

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

    private fun idField(signature: MethodSignature, param: String): String? = when {
        param in ID_FIELDS -> param
        param == "id" && signature.declaringType == CrawlTools::class.java -> LogFields.CRAWL_ID
        else -> null
    }

    companion object {
        private val ID_FIELDS = setOf(LogFields.TRANSACTION_ID, LogFields.QUESTION_ID, LogFields.RAW_MESSAGE_ID, LogFields.CRAWL_ID)

        private val QUIET_TOOLS = setOf("app_logs")
    }
}
