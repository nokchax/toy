package com.nokchax.toy.bot.ledger

/** 훑는 작업에서 한 건을 처리한 결과. STOP 이면 남은 것은 다음 차례에 */
enum class SweepResult { DONE, SKIPPED, STOP }

/** 하나씩 처리하다 STOP 이 나오면 멈춘다. DONE 수 */
fun <T> Iterable<T>.sweep(each: (T) -> SweepResult): Int = asSequence().map(each).takeWhile { it != SweepResult.STOP }.count { it == SweepResult.DONE }
