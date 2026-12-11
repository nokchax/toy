package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.telegram.SendException
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.ledger.LedgerTemplateProposalStatus
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import com.nokchax.toy.common.ledger.template.DraftTarget
import com.nokchax.toy.common.ledger.template.LedgerTemplateService
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.inJob
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Component
class LedgerTemplateDraftJob(
    private val templateService: LedgerTemplateService,
    private val categoryService: LedgerCategoryService,
    private val interpreter: AnswerInterpreter,
    private val sender: TelegramSender,
) {
    private val log = KotlinLogging.logger {}
    private val lock = ReentrantLock()

    @Scheduled(fixedDelayString = "\${toy.ledger.template-interval:30s}")
    fun sweep() {
        inJob("ledger-template") {
            draftPending()
            askDrafted()
        }
    }

    fun draftPending(): Int {
        if (!interpreter.enabled) return 0
        return lock.withLock {
            templateService.draftTargets().sweep { withLogFields(LogFields.RAW_MESSAGE_ID to it.rawMessageId) { draft(it) } }
        }
    }

    private fun draft(target: DraftTarget): SweepResult {
        val proposal = try {
            templateService.saveDraft(target.rawMessageId, interpreter.draftTemplate(target.body, target.sender, categoryService.choices(target.chatId)))
        } catch (e: InterpretException) {
            if (e.retryLater) {
                log.warn { "템플릿 초안 만들기 실패, 다음에 다시: ${e.message}" }
                return SweepResult.STOP
            }
            log.warn { "템플릿 초안 만들기 포기: ${e.message}" }
            templateService.failDraft(target.rawMessageId, e.message ?: "초안을 만들지 못함")
        } ?: return SweepResult.SKIPPED

        if (proposal.status == LedgerTemplateProposalStatus.FAILED) notify(proposal.chatId, LedgerTemplateFormats.failed(proposal))
        return SweepResult.DONE
    }

    fun askDrafted(): Int {
        if (!sender.enabled) return 0
        return lock.withLock {
            templateService.toAsk().count { proposal ->
                try {
                    val messageId = sender.send(proposal.chatId, LedgerTemplateFormats.proposal(proposal), LedgerTemplateFormats.proposalButtons(proposal))
                    templateService.markAsked(proposal.id, messageId)
                    log.info { "새 형식 템플릿 초안 #${proposal.id} 를 물음 (message=$messageId)" }
                    true
                } catch (e: SendException) {
                    log.warn { "템플릿 초안 #${proposal.id} 묻기 실패, 다음에 다시: ${e.message}" }
                    false
                }
            }
        }
    }

    private fun notify(chatId: Long, text: String) {
        if (!sender.enabled) return
        try {
            sender.send(chatId, text)
        } catch (e: SendException) {
            log.warn { "템플릿 초안 실패 알림을 보내지 못함: ${e.message}" }
        }
    }
}
