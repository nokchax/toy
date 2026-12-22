package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.clipForLog
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.aspectj.lang.ProceedingJoinPoint
import org.aspectj.lang.annotation.Around
import org.aspectj.lang.annotation.Aspect
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper

@Aspect
@Component
class McpToolLogAspect(
    private val jsonMapper: JsonMapper,
) {
    private val log = KotlinLogging.logger {}

    @Around("@annotation(org.springframework.ai.mcp.annotation.McpTool)")
    fun around(joinPoint: ProceedingJoinPoint): Any? {
        val call = McpToolCall.of(joinPoint)
        return withLogFields(LogFields.TOOL to call.tool, *call.idFields.toTypedArray()) { proceed(joinPoint, call) }
    }

    private fun proceed(joinPoint: ProceedingJoinPoint, call: McpToolCall): Any? = try {
        joinPoint.proceed().also { logSuccess(call, it) }
    } catch (e: BotException) {
        logRejected(call, e)
        throw e
    } catch (e: Exception) {
        logFailed(call, e)
        throw e
    }

    private fun logSuccess(call: McpToolCall, result: Any?) = log.atInfo {
        message = "MCP 도구 성공"
        payload = mapOf("elapsedTime" to call.elapsedTime()) + resultField(call, result)
    }

    private fun logRejected(call: McpToolCall, e: BotException) = log.atWarn {
        message = "MCP 도구 거절"
        payload = mapOf("elapsedTime" to call.elapsedTime(), "mcpError" to e.message)
    }

    private fun logFailed(call: McpToolCall, e: Exception) = log.atError {
        message = "MCP 도구 실패"
        cause = e
        payload = mapOf("elapsedTime" to call.elapsedTime())
    }

    private fun resultField(call: McpToolCall, result: Any?): Map<String, Any?> {
        if (call.quiet) return emptyMap()
        return mapOf("mcpResult" to resultText(result))
    }

    private fun resultText(result: Any?): String = runCatching { clipForLog(jsonMapper.writeValueAsBytes(result)) }
        .getOrElse { "(JSON 으로 못 바꿈: ${it.javaClass.simpleName})" }
}
