package com.nokchax.toy.bot.command

interface CommandHandler

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class BotCommand(
    val name: String,
    val aliases: Array<String> = [],
    val description: String = "",
)

/** 한 명령의 하위 명령을 주제별로 나눈 핸들러. 이름 · 별칭 · 설명은 그 명령의 [BotCommand] 핸들러에만 둔다 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class SubCommandsOf(val command: String)

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class SubCommand(
    val name: String,
    val aliases: Array<String> = [],
    val usage: String = "",
    val description: String = "",
)
