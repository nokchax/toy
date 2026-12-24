package com.nokchax.toy.bot.command

import com.nokchax.toy.common.exception.botError
import org.springframework.aop.support.AopUtils
import org.springframework.stereotype.Component
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

@Component
class CommandRegistry(handlers: List<CommandHandler>) {

    val commands: List<CommandSpec> = commandsOf(handlers).sortedBy { it.name }

    private val byName: Map<String, CommandSpec> = byKey(commands, { listOf(it.name) + it.aliases }) { "명령어 이름이 겹침: /$it" }

    fun find(name: String): CommandSpec? = byName[name.lowercase()]

    private fun commandsOf(handlers: List<CommandHandler>): List<CommandSpec> {
        val (parts, owners) = handlers.partition { it.commandToJoin() != null }
        val partsByCommand = parts.groupBy { it.commandToJoin() }
        val commands = owners.map { CommandSpec.of(it, partsByCommand[it.command().name].orEmpty()) }
        val unowned = partsByCommand.keys - commands.map { it.name }.toSet()
        require(unowned.isEmpty()) { "@BotCommand 핸들러가 없는 명령의 하위 명령: $unowned" }
        return commands
    }
}

private val CommandHandler.type: Class<*> get() = AopUtils.getTargetClass(this)

private fun CommandHandler.command(): BotCommand = type.getAnnotation(BotCommand::class.java) ?: error("${type.simpleName} 에 @BotCommand 가 없음")

private fun CommandHandler.commandToJoin(): String? = type.getAnnotation(SubCommandsOf::class.java)?.command

/** JVM 이 메서드를 주는 순서는 실행마다 다를 수 있어 이름순으로 늘어놓는다 */
private fun CommandHandler.subCommands(): List<SubCommandSpec> = type.declaredMethods.mapNotNull { method ->
    method.getAnnotation(SubCommand::class.java)?.let { SubCommandSpec(it, method, this) }
}.sortedBy { it.name }

private fun <T> byKey(items: List<T>, keys: (T) -> List<String>, duplicated: (String) -> String): Map<String, T> = buildMap {
    items.forEach { item -> keys(item).forEach { key -> require(put(key, item) == null) { duplicated(key) } } }
}

class CommandSpec(
    val name: String,
    val aliases: List<String>,
    val description: String,
    val subCommands: List<SubCommandSpec>,
) {
    private val default = subCommands.firstOrNull { it.name.isEmpty() }
    private val byName = byKey(subCommands.filter { it.name.isNotEmpty() }, { listOf(it.name) + it.aliases }) { "/$name 의 하위 명령 이름이 겹침: $it" }

    init {
        require(subCommands.count { it.name.isEmpty() } <= 1) { "/$name 의 기본 하위 명령이 여럿임" }
    }

    fun resolve(request: BotRequest): Pair<SubCommandSpec, BotRequest> {
        request.arg(0)?.lowercase()?.let { first -> byName[first]?.let { return it to request.shift() } }
        return (default ?: botError(usage())) to request
    }

    fun usage(): String = buildString {
        append("/").append(name)
        if (description.isNotBlank()) append(" — ").append(description)
        subCommands.filter { it.usage.isNotBlank() }.forEach { append("\n").append(it.usage) }
    }

    companion object {
        fun of(handler: CommandHandler, parts: List<CommandHandler>): CommandSpec {
            val command = handler.command()
            val subCommands = (listOf(handler) + parts.sortedBy { it.type.name }).flatMap { it.subCommands() }.sortedBy { it.order }
            return CommandSpec(command.name, command.aliases.toList(), command.description, subCommands)
        }
    }
}

class SubCommandSpec(
    annotation: SubCommand,
    private val method: Method,
    private val bean: Any,
) {
    val name: String = annotation.name
    val aliases: List<String> = annotation.aliases.toList()
    val usage: String = annotation.usage
    val description: String = annotation.description
    val order: Int = if (name.isEmpty()) -1 else 0

    init {
        val params = method.parameterTypes
        require(params.isEmpty() || (params.size == 1 && params[0] == BotRequest::class.java)) {
            "${method.name}: 인자는 없거나 BotRequest 하나여야 함"
        }
        method.isAccessible = true
    }

    fun invoke(request: BotRequest): Any? = try {
        if (method.parameterCount == 0) method.invoke(bean) else method.invoke(bean, request)
    } catch (e: InvocationTargetException) {
        throw e.targetException
    }
}
