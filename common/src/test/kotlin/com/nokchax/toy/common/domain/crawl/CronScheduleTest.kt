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
    @CsvSource(
        delimiter = '|',
        value = [
            "60m | 분 단위는 1~59m 로 적어줘라옹",
            "99999999999m | 분 단위는 1~59m 로 적어줘라옹",
            "24h | 시간 단위는 1~23h 로 적어줘라옹",
            "99999999999h | 시간 단위는 1~23h 로 적어줘라옹",
            "' 1 2 3' | cron 형식이 아니다옹:  1 2 3 (예: 10m, \"*/10 * * * *\")",
            "a b c d e | cron 형식이 잘못됐다옹: 0 a b c d e",
            "0 0 0 31 2 * | 다음 실행 시각이 없는 cron 이다옹: 0 0 0 31 2 *",
            "*/10 * * * * * | 크롤 주기는 최소 1분이다옹: */10 * * * * *",
        ],
    )
    fun `쓸 수 없는 주기는 이유를 말한다`(input: String, reason: String) {
        assertThatThrownBy { CronSchedule.normalize(input) }.isInstanceOf(BotException::class.java).hasMessage(reason)
    }

    @ParameterizedTest
    @ValueSource(strings = ["0m", "60m", "0h", "24h"])
    fun `범위를 벗어난 줄임말은 거부한다`(input: String) {
        assertThatThrownBy { CronSchedule.normalize(input) }
            .isInstanceOf(BotException::class.java)
    }
}
