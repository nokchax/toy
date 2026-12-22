package com.nokchax.toy.bot.command

import com.nokchax.toy.bot.config.TelegramProperties
import com.nokchax.toy.common.exception.BotException
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component

@Component
class CommandDispatcher(
    private val registry: CommandRegistry,
    private val properties: TelegramProperties,
) {
    private val log = KotlinLogging.logger {}

    fun isAllowed(chatId: Long): Boolean = chatId in properties.allowedChatIds

    fun dispatch(request: BotRequest): BotResponse? {
        if (properties.allowedChatIds.isEmpty()) {
            return TextResponse("아직 허용된 채팅이 없다옹.\n이 채팅의 id: ${request.chatId}\nTOY_TELEGRAM_ALLOWED_CHAT_IDS 에 추가해줘라옹")
        }
        if (!isAllowed(request.chatId)) {
            log.warn { "허용되지 않은 채팅의 명령 무시" }
            return null
        }
        val command = registry.find(request.command) ?: return TextResponse("모르는 명령이다옹. /help 를 봐줘라옹")
        return run(command, request)
    }

    private fun run(command: CommandSpec, request: BotRequest): BotResponse = try {
        val (subCommand, subRequest) = command.resolve(request)
        toResponse(subCommand.invoke(subRequest))
    } catch (e: BotException) {
        TextResponse(e.message ?: "잘못된 요청이다옹")
    } catch (e: Exception) {
        log.error(e) { "명령 실패: /${request.command} (인자 ${request.args.size}개)" }
        TextResponse("망가졌다옹… (${e.javaClass.simpleName}) 로그를 확인해줘라옹")
    }

    private fun toResponse(result: Any?): BotResponse = when (result) {
        is BotResponse -> result
        is String -> TextResponse(result)
        else -> TextResponse("완료다옹")
    }
}
