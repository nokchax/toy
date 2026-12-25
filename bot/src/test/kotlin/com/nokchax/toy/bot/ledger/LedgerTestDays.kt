package com.nokchax.toy.bot.ledger

import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 카드 문자에 찍히는 어제 날짜 `MM/dd` (한국 시간) */
val yesterday: String = LocalDate.now(ZoneId.of("Asia/Seoul")).minusDays(1).format(DateTimeFormatter.ofPattern("MM/dd"))
