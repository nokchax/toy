package com.nokchax.toy.common.logging

import com.nokchax.toy.common.function.trimToNull

/** 요청 로그에 넣을 값을 만든다. 비밀 값은 가리고 본문은 앞부분만 남긴다 */
internal object RequestLogFields {
    fun summary(method: String, uri: String, status: Int, elapsedMs: Long) = "$method $uri → $status (${elapsedMs}ms)"

    fun headers(names: List<String>, values: (String) -> List<String>): Map<String, String> = names.associate { name ->
        name.lowercase() to if (name.lowercase() in SECRET_HEADERS) MASK else values(name).joinToString(", ")
    }

    fun maskQuery(query: String?): String? = query?.split("&")?.joinToString("&") { pair ->
        val key = pair.substringBefore("=")
        if (key.lowercase() in SECRET_QUERY && pair.contains("=")) "$key=$MASK" else pair
    }

    fun clientIp(forwardedFor: String?, remoteAddr: String?): String? = forwardedFor?.substringBefore(',').trimToNull() ?: remoteAddr

    fun body(bytes: ByteArray, contentType: String?, total: Long = bytes.size.toLong()): String? {
        if (bytes.isEmpty()) return null
        val type = contentType?.lowercase() ?: ""
        if (TEXT_TYPES.none { it in type } && type.isNotEmpty()) return "(${type.substringBefore(";")} ${maxOf(total, bytes.size.toLong())} bytes)"
        return clipForLog(bytes, total)
    }

    fun jsonObject(map: Map<String, String>): String? = map.takeIf { it.isNotEmpty() }
        ?.entries?.joinToString(",", "{", "}") { (key, value) -> "${jsonString(key)}:${jsonString(value)}" }

    private fun jsonString(text: String): String = buildString {
        append('"')
        text.forEach { c ->
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '\n' -> append("\\n")
                c == '\r' -> append("\\r")
                c == '\t' -> append("\\t")
                c < ' ' -> append("\\u%04x".format(c.code))
                else -> append(c)
            }
        }
        append('"')
    }

    private val SECRET_HEADERS = setOf("authorization", "x-api-key", "cookie", "set-cookie", "proxy-authorization")
    private val SECRET_QUERY = setOf("code", "state", "token", "access_token", "key", "api_key", "password", "secret")
    private val TEXT_TYPES = listOf("json", "text/plain", "xml", "x-www-form-urlencoded", "javascript")
    private const val MASK = "***"
}
