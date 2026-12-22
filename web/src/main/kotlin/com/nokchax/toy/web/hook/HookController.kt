package com.nokchax.toy.web.hook

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController

@RestController
class HookController(
    private val ingestService: LedgerIngestService,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @PostMapping("/hook/notifications")
    fun notification(
        request: HttpServletRequest,
        @RequestHeader("X-Source-App", required = false) sourceApp: String?,
    ): ResponseEntity<Map<String, String>> {
        val body = readBody(request) ?: return tooLarge()
        val result = ingestService.ingestNotification(chatId, sourceApp, body)
        return ResponseEntity.ok(mapOf("status" to result.name.lowercase()))
    }

    /** charset 이 없어도 UTF-8 로 읽는다. 너무 길면 null */
    private fun readBody(request: HttpServletRequest): String? {
        val bytes = request.inputStream.readNBytes(MAX_BYTES + 1)
        if (bytes.size > MAX_BYTES) return null
        return String(bytes, Charsets.UTF_8).takeUnless { LedgerIngestService.tooLong(it) }
    }

    private fun tooLarge() = ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).body(mapOf("error" to "too large"))

    companion object {
        private const val MAX_BYTES = 16 * 1024
    }
}
