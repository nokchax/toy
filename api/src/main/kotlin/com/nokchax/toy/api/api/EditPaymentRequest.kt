package com.nokchax.toy.api.api

data class EditPaymentRequest(
    val merchant: String? = null,
    val paymentMethod: String? = null,
)
