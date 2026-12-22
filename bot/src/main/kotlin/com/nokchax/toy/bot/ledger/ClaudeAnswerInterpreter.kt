package com.nokchax.toy.bot.ledger

import com.anthropic.models.messages.Base64ImageSource
import com.anthropic.models.messages.ContentBlockParam
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.ledger.item.ItemView
import com.nokchax.toy.common.ledger.item.NewItem
import com.nokchax.toy.common.ledger.item.PaymentInfo
import com.nokchax.toy.common.ledger.parse.NotificationTemplate
import com.nokchax.toy.common.ledger.template.TemplateDraft
import org.springframework.stereotype.Component
import java.time.format.DateTimeFormatter
import java.util.Base64

@Component
class ClaudeAnswerInterpreter(
    private val claude: ClaudeClient,
) : AnswerInterpreter {

    override val enabled: Boolean get() = claude.enabled

    override fun interpret(payment: PaymentInfo, answer: String, categories: List<Category>): List<NewItem> = claude.call("ledger.answer", answerParams(payment, answer, categories)).toNewItems()

    override fun interpretManual(text: String, categories: List<Category>): ManualExpense? = claude.call("ledger.manual", manualParams(text, categories)).toExpense()

    override fun interpretImage(payment: PaymentInfo, jpeg: ByteArray, caption: String?, categories: List<Category>): List<NewItem> = claude.call("ledger.image", imageParams(payment, jpeg, caption, categories)).toNewItems()

    override fun interpretManualImage(jpeg: ByteArray, caption: String?, categories: List<Category>): ManualExpense? = claude.call("ledger.manual-image", manualImageParams(jpeg, caption, categories)).toExpense()

    override fun revise(payment: PaymentInfo, current: List<ItemView>, request: String, categories: List<Category>): List<NewItem> = claude.call("ledger.revise", reviseParams(payment, current, request, categories)).toNewItems()

    override fun guessCategory(merchant: String, categories: List<Category>): String? = claude.call("ledger.guess-category", guessParams(merchant, categories)).confidentCategory()

    override fun draftTemplate(body: String, sender: String?): TemplateDraft = claude.call("ledger.template-draft", templateParams(body, sender)).toDraft()

    internal fun answerParams(payment: PaymentInfo, answer: String, categories: List<Category>) = claude.params(
        ClaudePrompts.ANSWER,
        categoryBlock(categories) + paymentBlock(payment) + block("answer", answer),
        ItemsOutput::class.java,
    )

    internal fun manualParams(text: String, categories: List<Category>) = claude.params(
        ClaudePrompts.MANUAL,
        categoryBlock(categories) + block("message", text),
        ManualOutput::class.java,
    )

    internal fun imageParams(payment: PaymentInfo, jpeg: ByteArray, caption: String?, categories: List<Category>) = claude.params(
        ClaudePrompts.IMAGE,
        listOf(image(jpeg), ContentBlockParam.ofText(categoryBlock(categories) + paymentBlock(payment) + captionBlock(caption))),
        ItemsOutput::class.java,
    )

    internal fun manualImageParams(jpeg: ByteArray, caption: String?, categories: List<Category>) = claude.params(
        ClaudePrompts.MANUAL_IMAGE,
        listOf(image(jpeg), ContentBlockParam.ofText(categoryBlock(categories) + captionBlock(caption))),
        ManualOutput::class.java,
    )

    internal fun reviseParams(payment: PaymentInfo, current: List<ItemView>, request: String, categories: List<Category>) = claude.params(
        ClaudePrompts.REVISE,
        categoryBlock(categories) + paymentBlock(payment) + itemsBlock(current) + block("request", request),
        ItemsOutput::class.java,
    )

    internal fun guessParams(merchant: String, categories: List<Category>) = claude.params(
        ClaudePrompts.GUESS,
        categoryBlock(categories) + block("merchant", merchant),
        GuessOutput::class.java,
    )

    internal fun templateParams(body: String, sender: String?) = claude.params(
        ClaudePrompts.TEMPLATE,
        "<sender>${sender ?: ""}</sender>\n" + block("notification", NotificationTemplate.normalize(body)),
        TemplateDraftOutput::class.java,
    )

    private fun block(tag: String, content: String) = "<$tag>\n$content\n</$tag>"

    private fun categoryBlock(categories: List<Category>) = block("categories", categories.joinToString("\n") { "- ${it.label}" }) + "\n"

    private fun paymentBlock(payment: PaymentInfo): String {
        val lines = listOfNotNull(
            "가맹점: ${payment.merchant}",
            "금액: ${payment.amount.toPlainString()} ${payment.currency}",
            "시각: ${payment.paidAt.format(TIME)}",
            payment.paymentMethod?.let { "결제수단: $it" },
        )
        return block("payment", lines.joinToString("\n")) + "\n"
    }

    private fun itemsBlock(items: List<ItemView>) = block("items", items.joinToString("\n") { itemLine(it) }) + "\n"

    private fun itemLine(item: ItemView): String {
        val amount = item.amount?.let { "${it.toPlainString()}원" } ?: "금액 모름"
        return "- ${item.name} ×${item.quantity} | $amount | ${item.category.label} | ${item.memo ?: ""}"
    }

    private fun captionBlock(caption: String?) = if (caption.isNullOrBlank()) "<caption></caption>" else block("caption", caption)

    private fun image(jpeg: ByteArray) = ContentBlockParam.ofImage(
        Base64ImageSource.builder().mediaType(Base64ImageSource.MediaType.IMAGE_JPEG).data(Base64.getEncoder().encodeToString(jpeg)).build(),
    )

    companion object {
        private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    }
}
