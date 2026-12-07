package com.nokchax.toy.external.hook

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController

/**
 * 폰(MacroDroid)이 결제 알림을 보내는 곳. 키 검사 · 요청 수 제한은 HookKeyFilter 가 한다.
 * 저장만 하고 데이터는 돌려주지 않는다 (키가 새도 가계부를 읽을 수 없다).
 */
@RestController
class HookController(
    private val ingestService: LedgerIngestService,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    /**
     * 본문은 알림 내용 그대로 (text/plain). 폰에서 JSON 을 만들면 따옴표 · 줄바꿈에서 깨지기 때문이다.
     * Content-Type 에 charset 이 없어도 UTF-8 로 읽는다 (Spring 기본은 text/plain 을 ISO-8859-1 로 읽어 한글이 깨진다).
     */
    @PostMapping("/hook/notifications")
    fun notification(
        request: HttpServletRequest,
        @RequestHeader("X-Source-App", required = false) sourceApp: String?,
    ): ResponseEntity<Map<String, String>> {
        val bytes = request.inputStream.readNBytes(MAX_BYTES + 1)
        val body = String(bytes, Charsets.UTF_8)
        if (bytes.size > MAX_BYTES || body.trim().length > LedgerRawMessage.BODY_LENGTH) {
            return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).body(mapOf("error" to "too large"))
        }

        val result = ingestService.ingestNotification(chatId, sourceApp, body)
        return ResponseEntity.ok(mapOf("status" to result.name.lowercase()))
    }

    companion object {
        /** 한글 4000자 = 12000 바이트 */
        private const val MAX_BYTES = 16 * 1024
    }
}
