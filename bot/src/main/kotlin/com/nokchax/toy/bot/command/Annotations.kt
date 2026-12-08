package com.nokchax.toy.bot.command

interface CommandHandler

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class BotCommand(
    val name: String,
    val aliases: Array<String> = [],
    val description: String = "",
)

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class SubCommand(
    val name: String,
    val aliases: Array<String> = [],
    val usage: String = "",
    val description: String = "",
)
