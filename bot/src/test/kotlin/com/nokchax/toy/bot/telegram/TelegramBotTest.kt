package com.nokchax.toy.bot.telegram

import com.fasterxml.jackson.databind.ObjectMapper
import com.nokchax.toy.bot.command.AskResponse
import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.CommandRegistry
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.bot.config.TelegramProperties
import com.nokchax.toy.bot.ledger.AnswerOutcome
import com.nokchax.toy.bot.ledger.LedgerAnswerHandler
import com.nokchax.toy.common.domain.ledger.ChatDirection
import com.nokchax.toy.common.ledger.chat.LedgerChatService
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.timeout
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.telegram.telegrambots.meta.api.objects.Update

class TelegramBotTest {
    private val dispatcher = mock(CommandDispatcher::class.java)
    private val sender = mock(TelegramSender::class.java)
    private val answerHandler = mock(LedgerAnswerHandler::class.java)
    private val chatService = mock(LedgerChatService::class.java)
    private val bot = TelegramBot(TelegramProperties(), dispatcher, CommandRegistry(emptyList()), sender, answerHandler, chatService)
    private val buttons = listOf(listOf(Button("목록", "/cr list")))

    @BeforeEach
    fun allowChat() {
        `when`(dispatcher.isAllowed(1)).thenReturn(true)
    }

    private fun receive(json: String) = bot.consume(listOf(MAPPER.readValue(json, Update::class.java)))

    private fun message(fields: String) = """{"update_id":7,"message":{"message_id":10,"date":1,"chat":{"id":1,"type":"private"},"from":{"id":5,"is_bot":false,"first_name":"a"},$fields}}"""

    @Test
    fun `명령은 새 메시지로 답하고 받은 글을 기록한다`() {
        `when`(dispatcher.dispatch(BotRequest(1, 5, 10, null, "cr", listOf("list")))).thenReturn(TextResponse("없다옹", buttons))

        receive(message(""""text":"/cr list""""))

        verify(sender, timeout(WAIT)).send(1, "없다옹", buttons)
        verify(chatService).record(1, ChatDirection.IN, "/cr list", telegramMessageId = 10, replyToMessageId = null)
    }

    @Test
    fun `버튼은 로딩 표시를 끄고 그 메시지를 고친다`() {
        `when`(dispatcher.dispatch(BotRequest(1, 5, 10, "cb", "cr", listOf("show", "3")))).thenReturn(TextResponse("상세"))

        receive(
            """{"update_id":7,"callback_query":{"id":"cb","from":{"id":5,"is_bot":false,"first_name":"a"},"chat_instance":"x","data":"/cr show 3",""" +
                """"message":{"message_id":10,"date":1,"chat":{"id":1,"type":"private"}}}}""",
        )

        verify(sender, timeout(WAIT)).edit(1, 10, "상세", emptyList())
        verify(sender).answerCallback("cb")
        verify(chatService).record(1, ChatDirection.IN, "(버튼) /cr show 3", telegramMessageId = null, replyToMessageId = 10)
    }

    @Test
    fun `답장을 받을 물음은 버튼을 눌렀어도 새 메시지로 보낸다`() {
        `when`(dispatcher.dispatch(BotRequest(1, 5, 10, "cb", "td", listOf("edit", "3")))).thenReturn(AskResponse("새 내용은?", "우유 사기"))

        receive(
            """{"update_id":7,"callback_query":{"id":"cb","from":{"id":5,"is_bot":false,"first_name":"a"},"chat_instance":"x","data":"/td edit 3",""" +
                """"message":{"message_id":10,"date":1,"chat":{"id":1,"type":"private"}}}}""",
        )

        verify(sender, timeout(WAIT)).ask(1, "새 내용은?", "우유 사기")
        verify(sender).answerCallback("cb")
        verify(sender, never()).edit(1, 10, "새 내용은?")
    }

    @Test
    fun `일반 글은 답으로 넘기고, 사진은 붙인 글과 함께 넘긴다`() {
        `when`(answerHandler.handle(1, 9, "아아")).thenReturn(AnswerOutcome("기록했다옹", buttons = buttons))

        receive(message(""""text":"아아","reply_to_message":{"message_id":9,"date":1,"chat":{"id":1,"type":"private"}}"""))
        verify(sender, timeout(WAIT)).send(1, "기록했다옹", buttons)
        verify(chatService).record(1, ChatDirection.IN, "아아", telegramMessageId = 10, replyToMessageId = 9)

        receive(message(""""caption":"내 것","photo":[{"file_id":"f","file_unique_id":"u","width":800,"height":600}]"""))
        verify(chatService, timeout(WAIT)).record(1, ChatDirection.IN, "(사진) 내 것", telegramMessageId = 10, replyToMessageId = null)
    }

    @Test
    fun `사진은 긴 변 1600 이하에서 가장 큰 것을, 모두 크면 가장 작은 것을 받는다`() {
        fun photo(id: String, width: Int, height: Int) = """{"file_id":"$id","file_unique_id":"$id","width":$width,"height":$height}"""
        val picked = mutableListOf<String>()
        `when`(sender.download(anyText())).thenAnswer { picked.add(it.getArgument(0)).let { ByteArray(0) } }
        `when`(answerHandler.handlePhoto(eq(1L), eq(null), eq(null), anyDownload())).thenAnswer {
            it.getArgument<() -> ByteArray>(3).invoke()
            AnswerOutcome("읽었다옹")
        }

        receive(message(""""photo":[${photo("small", 320, 240)},${photo("fit", 1600, 1200)},${photo("huge", 2560, 1920)}]"""))
        verify(sender, timeout(WAIT)).download("fit")

        receive(message(""""photo":[${photo("big", 2000, 1500)},${photo("bigger", 4000, 3000)}]"""))
        verify(sender, timeout(WAIT)).download("big")
    }

    @Test
    fun `글을 처리하다 예상 못 한 오류가 나면 망가졌다고 답한다`() {
        `when`(answerHandler.handle(1, null, "아아")).thenThrow(IllegalStateException("버그"))

        receive(message(""""text":"아아""""))

        verify(sender, timeout(WAIT)).send(1, "망가졌다옹… (IllegalStateException) 로그를 확인해줘라옹")
    }

    @Test
    fun `허용하지 않은 채팅의 글은 기록도 답도 하지 않는다`() {
        `when`(dispatcher.isAllowed(1)).thenReturn(false)

        receive(message(""""text":"아아""""))

        verify(dispatcher, timeout(WAIT).times(2)).isAllowed(1)
        verifyNoInteractions(answerHandler, chatService)
        verify(sender, never()).send(1, "")
    }

    private fun anyText(): String = anyString() ?: ""

    private fun anyDownload(): () -> ByteArray = any<() -> ByteArray>() ?: { ByteArray(0) }

    companion object {
        private const val WAIT = 3_000L
        private val MAPPER = ObjectMapper()
    }
}
