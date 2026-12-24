package com.nokchax.toy.common.domain.crawl

import com.nokchax.toy.common.exception.botError
import org.springframework.scheduling.support.CronExpression
import java.time.Duration
import java.time.ZonedDateTime

object CronSchedule {
    fun normalize(input: String): String {
        val value = input.trim()
        fromShorthand(value)?.let { return it }

        val cron = withSeconds(value) ?: botError("cron 형식이 아니다옹: $input (예: 10m, \"*/10 * * * *\")")
        checkInterval(cron, input)
        return cron
    }

    fun next(cron: String, from: ZonedDateTime): ZonedDateTime? = parse(cron).next(from)

    /** 10m, 3h 같은 줄임말. 줄임말이 아니면 null */
    private fun fromShorthand(value: String): String? {
        val (amountText, unit) = SHORTHAND.matchEntire(value.lowercase())?.destructured ?: return null
        val amount = amountText.toIntOrNull() ?: Int.MAX_VALUE // Int 를 넘는 수도 범위 밖이다
        return when (unit) {
            "m" -> if (amount in 1..59) "0 */$amount * * * *" else botError("분 단위는 1~59m 로 적어줘라옹")
            else -> if (amount in 1..23) "0 0 */$amount * * *" else botError("시간 단위는 1~23h 로 적어줘라옹")
        }
    }

    /** 초가 없는 5자리면 0초를 붙인다. 5 · 6자리가 아니면 null */
    private fun withSeconds(value: String): String? = when (value.split(BLANKS).size) {
        5 -> "0 $value"
        6 -> value
        else -> null
    }

    private fun checkInterval(cron: String, input: String) {
        val expression = parse(cron)
        val first = expression.next(ZonedDateTime.now()) ?: botError("다음 실행 시각이 없는 cron 이다옹: $input")
        val second = expression.next(first) ?: return
        if (Duration.between(first, second) < MIN_INTERVAL) botError("크롤 주기는 최소 1분이다옹: $input")
    }

    private fun parse(cron: String): CronExpression = try {
        CronExpression.parse(cron)
    } catch (e: IllegalArgumentException) {
        botError("cron 형식이 잘못됐다옹: $cron")
    }

    private val MIN_INTERVAL: Duration = Duration.ofMinutes(1)
    private val SHORTHAND = Regex("""^(\d+)([mh])$""")
    private val BLANKS = Regex("\\s+")
}
