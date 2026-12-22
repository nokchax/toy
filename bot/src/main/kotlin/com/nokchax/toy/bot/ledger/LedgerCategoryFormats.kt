package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.ledger.item.PaymentItems

object LedgerCategoryFormats {
    fun categoryPicker(p: PaymentItems): String = "${LedgerFormats.paymentItems(p)}\n\n🏷 어떤 분류로 바꿀까옹? 품목이 여럿이면 모두 바꾼다옹"

    /** 콜백 64바이트 제한이라 이름 대신 순번을 보낸다 (대분류 순번 · choices 순번) */
    fun majorButtons(transactionId: Long, choices: List<Category>, current: Category?): List<List<Button>> {
        val majors = majors(choices).mapIndexed { i, major ->
            val withoutMinor = choices.indexOf(Category(major))
            val callback = if (withoutMinor >= 0) setCategory(transactionId, withoutMinor) else "/lg recat $transactionId ${i + 1}"
            Button(checked(major, major == current?.major), callback)
        }
        return majors.chunked(BUTTONS_IN_ROW) + listOf(listOf(keepButton(transactionId)))
    }

    fun minorButtons(transactionId: Long, major: String, choices: List<Category>, current: Category?): List<List<Button>> {
        val minors = choices.withIndex().filter { (_, category) -> category.major == major }
            .map { (i, category) -> Button(checked(category.minor ?: category.major, category == current), setCategory(transactionId, i)) }
        return minors.chunked(BUTTONS_IN_ROW) + listOf(listOf(Button("← 대분류", "/lg recat $transactionId"), keepButton(transactionId)))
    }

    fun majors(choices: List<Category>): List<String> = choices.map { it.major }.distinct()

    fun categories(list: List<Category>): String = buildString {
        append("🏷 분류")
        list.groupBy { it.major }.forEach { (major, rows) ->
            val minors = rows.mapNotNull { it.minor }
            append("\n$major")
            if (minors.isNotEmpty()) append(" > ${minors.joinToString(" · ")}")
        }
        append("\n\n추가: /lg cat add 식비 야식 · /lg cat add 반려동물")
        append("\n삭제: /lg cat del 식비 야식 (그 분류 품목은 식비 > 기타로)")
    }

    private fun checked(label: String, current: Boolean): String = if (current) "✔ $label" else label

    private fun setCategory(transactionId: Long, choiceIndex: Int): String = "/lg setcat $transactionId ${choiceIndex + 1}"

    private fun keepButton(transactionId: Long) = Button("↩️ 그대로", "/lg items $transactionId")

    private const val BUTTONS_IN_ROW = 3
}
