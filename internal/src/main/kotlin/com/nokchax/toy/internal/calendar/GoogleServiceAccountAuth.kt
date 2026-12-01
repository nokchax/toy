package com.nokchax.toy.internal.calendar

import com.nokchax.toy.common.exception.botError
import org.springframework.http.MediaType
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Clock
import java.time.Instant
import java.util.Base64

/**
 * 서비스 계정 키로 access token 을 받는다 (OAuth 2.0 JWT bearer). 토큰은 만료 1분 전까지 다시 쓴다.
 * 키는 처음 쓸 때 읽는다 (설정이 없어도 앱은 뜬다). 토큰 발급 요청 · 응답은 비밀이라 기록하지 않는다.
 */
class GoogleServiceAccountAuth(
    keyText: String,
    private val scope: String,
    private val clock: Clock,
    private val tokenClient: RestClient,
) {
    private val key by lazy { parseKey(keyText) }
    private var token: String? = null
    private var expiresAt: Instant = Instant.MIN

    @Synchronized
    fun accessToken(): String {
        val now = clock.instant()
        token?.takeIf { now.isBefore(expiresAt.minusSeconds(60)) }?.let { return it }

        val form = LinkedMultiValueMap<String, String>().apply {
            add("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer")
            add("assertion", assertion(now))
        }
        val response = tokenClient.post().uri(key.tokenUri).contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form)
            .retrieve().body(Map::class.java) ?: botError("구글 토큰 응답이 비었다옹")
        val accessToken = response["access_token"] as? String ?: botError("구글 토큰 응답에 access_token 이 없다옹")
        token = accessToken
        expiresAt = now.plusSeconds((response["expires_in"] as? Number)?.toLong() ?: 3600)
        return accessToken
    }

    /** 서명한 JWT (RS256). iat · exp 는 초 단위, 한 시간짜리 */
    internal fun assertion(now: Instant): String {
        val iat = now.epochSecond
        val header = base64Url("""{"alg":"RS256","typ":"JWT"}""".toByteArray())
        val claims = base64Url("""{"iss":"${key.clientEmail}","scope":"$scope","aud":"${key.tokenUri}","iat":$iat,"exp":${iat + 3600}}""".toByteArray())
        val signature = Signature.getInstance("SHA256withRSA").apply {
            initSign(key.privateKey)
            update("$header.$claims".toByteArray())
        }.sign()
        return "$header.$claims.${base64Url(signature)}"
    }

    private class Key(val clientEmail: String, val tokenUri: String, val privateKey: PrivateKey)

    companion object {
        private val JSON = JsonMapper.builder().build()

        private fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

        /** base64 로 감싼 키 JSON 또는 JSON 그대로 */
        private fun parseKey(text: String): Key {
            if (text.isBlank()) botError("구글 서비스 계정 키 설정이 없다옹")
            val json = text.trim().let { if (it.startsWith("{")) it else Base64.getMimeDecoder().decode(it).toString(Charsets.UTF_8) }
            val node = JSON.readTree(json)
            fun field(name: String) = node.path(name).asString("").ifBlank { botError("구글 서비스 계정 키에 $name 이 없다옹") }
            val pem = field("private_key").replace(Regex("-----[A-Z ]+-----"), "").replace(Regex("\\s"), "")
            val privateKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)))
            return Key(field("client_email"), node.path("token_uri").asString("").ifBlank { "https://oauth2.googleapis.com/token" }, privateKey)
        }
    }
}
