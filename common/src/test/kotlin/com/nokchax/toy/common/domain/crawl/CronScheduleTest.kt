package com.nokchax.toy.common.domain.crawl

import com.nokchax.toy.common.exception.BotException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

class CronScheduleTest {

    @ParameterizedTest
    @CsvSource(
        "1m,  0 */1 * * * *",
        "10m, 0 */10 * * * *",
        "59m, 0 */59 * * * *",
        "1h,  0 0 */1 * * *",
        "3h,  0 0 */3 * * *",
        "23h, 0 0 */23 * * *",
        "1H,  0 0 */1 * * *",
        "' 30m ', 0 */30 * * * *",
    )
    fun `줄임말을 Spring cron 으로 바꾼다`(input: String, expected: String) {
        assertThat(CronSchedule.normalize(input)).isEqualTo(expected)
    }

    @ParameterizedTest
    @ValueSource(strings = ["0m", "60m", "0h", "24h"])
    fun `범위를 벗어난 줄임말은 거부한다`(input: String) {
        assertThatThrownBy { CronSchedule.normalize(input) }
            .isInstanceOf(BotException::class.java)
    }
}
