package com.nokchax.toy.bot.ledger

enum class SweepResult { DONE, SKIPPED, STOP }

fun <T> Iterable<T>.sweep(each: (T) -> SweepResult): Int = asSequence().map(each).takeWhile { it != SweepResult.STOP }.count { it == SweepResult.DONE }
