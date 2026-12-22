package com.nokchax.toy.web.web

import org.springframework.stereotype.Controller
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ResponseBody

@Controller
class HomeController {
    @GetMapping("/")
    fun home() = "redirect:/ledger"

    @GetMapping("/health")
    @ResponseBody
    fun health() = mapOf("status" to "ok")
}
