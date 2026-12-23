package com.nokchax.toy.bot.command

/** 채팅에서 [text] 를 보낸 것처럼 명령을 돌리고 답을 받는다 */
fun CommandDispatcher.reply(chatId: Long, text: String): TextResponse = dispatch(BotRequest.parse(text, chatId)!!) as TextResponse
