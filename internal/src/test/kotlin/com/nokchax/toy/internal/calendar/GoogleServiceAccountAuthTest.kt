package com.nokchax.toy.internal.calendar

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.content
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import java.security.KeyPairGenerator
import java.security.Signature
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64

class GoogleServiceAccountAuthTest {
    private val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val pem = "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(keyPair.private.encoded) + "\n-----END PRIVATE KEY-----\n"
    private val keyJson = """{"type":"service_account","client_email":"toy@project.iam.gserviceaccount.com","private_key":"${pem.replace("\n", "\\n")}","token_uri":"https://oauth2.example.com/token"}"""
    private val clock = Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC)

    @Test
    fun `서비스 계정 키(base64)로 서명한 JWT 를 만든다`() {
        val auth = GoogleServiceAccountAuth(Base64.getEncoder().encodeToString(keyJson.toByteArray()), CalendarConfig.SCOPE, clock, RestClient.create())

        val (header, claims, signature) = auth.assertion(clock.instant()).split(".")

        val decoded = Base64.getUrlDecoder().decode(claims).toString(Charsets.UTF_8)
        assertThat(decoded).contains("\"iss\":\"toy@project.iam.gserviceaccount.com\"", "\"aud\":\"https://oauth2.example.com/token\"", "\"scope\":\"${CalendarConfig.SCOPE}\"")
            .contains("\"iat\":1796083200", "\"exp\":1796086800")
        val verified = Signature.getInstance("SHA256withRSA").apply {
            initVerify(keyPair.public)
            update("$header.$claims".toByteArray())
        }.verify(Base64.getUrlDecoder().decode(signature))
        assertThat(verified).isTrue()
    }

    @Test
    fun `토큰은 한 번 받아 만료 전까지 다시 쓴다`() {
        val builder = RestClient.builder()
        val server = MockRestServiceServer.bindTo(builder).build()
        server.expect(requestTo("https://oauth2.example.com/token"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(content().string(org.hamcrest.Matchers.startsWith("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion=")))
            .andRespond(withSuccess("""{"access_token":"ya29.token","expires_in":3599,"token_type":"Bearer"}""", MediaType.APPLICATION_JSON))
        val auth = GoogleServiceAccountAuth(keyJson, CalendarConfig.SCOPE, clock, builder.build())

        assertThat(auth.accessToken()).isEqualTo("ya29.token")
        assertThat(auth.accessToken()).isEqualTo("ya29.token")
        server.verify()
    }
}
