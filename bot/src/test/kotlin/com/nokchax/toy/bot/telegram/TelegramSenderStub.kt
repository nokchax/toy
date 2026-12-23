package com.nokchax.toy.bot.telegram

import com.nokchax.toy.bot.command.Button
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.`when`

private const val FIRST_MESSAGE_ID = 700

/** 가짜 발송을 켠다. 보낼 때마다 [onSend] 를 부르고 [firstMessageId] 부터 하나씩 늘린 메시지 번호를 준다 */
fun TelegramSender.stubSend(firstMessageId: Int = FIRST_MESSAGE_ID, onSend: (text: String, buttons: List<List<Button>>) -> Unit = { _, _ -> }) {
    var nextMessageId = firstMessageId
    `when`(enabled).thenReturn(true)
    doAnswer {
        onSend(it.getArgument(1), it.getArgument(2))
        nextMessageId++
    }.`when`(this).send(anyLong(), anyString(), anyList(), anyBoolean())
}
