package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.elapsedMs
import org.aspectj.lang.ProceedingJoinPoint
import org.aspectj.lang.reflect.MethodSignature
import org.springframework.ai.mcp.annotation.McpTool

/** 로그에 남길 MCP 도구 호출 한 번. quiet 면 결과와 id 를 남기지 않는다 */
internal class McpToolCall private constructor(
    val tool: String,
    val quiet: Boolean,
    val idFields: List<Pair<String, Any?>>,
) {
    private val startedNanos = System.nanoTime()

    fun elapsedTime(): Long = elapsedMs(startedNanos)

    companion object {
        private val ID_FIELDS = setOf(LogFields.TRANSACTION_ID, LogFields.QUESTION_ID, LogFields.RAW_MESSAGE_ID, LogFields.CRAWL_ID)

        private val QUIET_TOOLS = setOf("app_logs")

        fun of(joinPoint: ProceedingJoinPoint): McpToolCall {
            val signature = joinPoint.signature as MethodSignature
            val tool = signature.method.getAnnotation(McpTool::class.java).name
            if (tool in QUIET_TOOLS) return McpToolCall(tool, quiet = true, idFields = emptyList())
            return McpToolCall(tool, quiet = false, idFields = idFields(signature, joinPoint.args))
        }

        private fun idFields(signature: MethodSignature, args: Array<Any?>): List<Pair<String, Any?>> = signature.parameterNames.zip(args)
            .mapNotNull { (param, value) -> idFieldName(signature, param)?.let { it to value } }

        private fun idFieldName(signature: MethodSignature, param: String): String? {
            if (param in ID_FIELDS) return param
            if (param == "id" && signature.declaringType == CrawlTools::class.java) return LogFields.CRAWL_ID
            return null
        }
    }
}
