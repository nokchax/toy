package com.nokchax.toy.web

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

private val client = HttpClient.newHttpClient()

/** 로그인하지 않은 브라우저처럼 연다. 다른 주소로 보내도 따라가지 않는다 */
fun getWithoutLogin(port: Int, path: String): HttpResponse<String> = client.send(
    HttpRequest.newBuilder(URI("http://localhost:$port$path")).GET().build(),
    HttpResponse.BodyHandlers.ofString(),
)
