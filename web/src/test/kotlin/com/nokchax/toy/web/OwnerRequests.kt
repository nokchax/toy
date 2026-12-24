package com.nokchax.toy.web

import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders

/** application-test.yaml 의 naver-allowed-ids */
const val OWNER_NAVER_ID = "owner-naver-id"

fun MockHttpServletRequestBuilder.asOwner(): MockHttpServletRequestBuilder = with(oauth2Login().attributes { it["id"] = OWNER_NAVER_ID })

fun MockMvc.getAsOwner(path: String): MockHttpServletResponse = perform(MockMvcRequestBuilders.get(path).asOwner()).andReturn().response

fun MockHttpServletResponse.body(): String = getContentAsString(Charsets.UTF_8)
