package com.nokchax.toy.web.web

private const val FULL = 100.0

/** 막대 너비 CSS. 비율은 0 ~ 1 이고 벗어나면 끝값으로 맞춘다 */
fun widthStyle(ratio: Double): String = "width: ${(ratio * FULL).coerceIn(0.0, FULL)}%"
