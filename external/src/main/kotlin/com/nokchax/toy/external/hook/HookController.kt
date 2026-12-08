package com.nokchax.toy.external.hook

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
        val bytes = request.inputStream.readNBytes(MAX_BYTES + 1)
        val body = String(bytes, Charsets.UTF_8)
        if (bytes.size > MAX_BYTES || LedgerIngestService.tooLong(body)) {
            return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).body(mapOf("error" to "too large"))
        }

        val result = ingestService.ingestNotification(chatId, sourceApp, body)
        return ResponseEntity.ok(mapOf("status" to result.name.lowercase()))
    }

    companion object {
        private const val MAX_BYTES = 16 * 1024
    }
}
