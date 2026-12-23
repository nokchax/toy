package com.nokchax.toy.web.hook

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

const val CARD_SMS = "[Web발신]\n신한카드(1234)승인 홍*동 12,500원(일시불)11/29 12:34 스타벅스강남점 누적1,234,567원"

/** 폰이 하듯이 테스트 서버의 알림 훅을 부른다 */
class HookClient(private val port: Int) {
    private val client = HttpClient.newHttpClient()

    fun post(body: String, key: String? = "hook-key", sourceApp: String? = "com.shcard.smartpay"): HttpResponse<String> {
        val request = HttpRequest.newBuilder(uri("/hook/notifications"))
            .header("Content-Type", "text/plain")
            .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray(Charsets.UTF_8)))
        key?.let { request.header("Authorization", "Bearer $it") }
        sourceApp?.let { request.header("X-Source-App", it) }
        return send(request)
    }

    fun get(path: String): HttpResponse<String> = send(HttpRequest.newBuilder(uri(path)).GET())

    private fun send(request: HttpRequest.Builder) = client.send(request.build(), HttpResponse.BodyHandlers.ofString())

    private fun uri(path: String) = URI("http://localhost:$port$path")
}
