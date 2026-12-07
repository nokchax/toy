package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.telegram.SendException
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.ledger.LedgerTemplateProposalStatus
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

/**
 * 맞는 템플릿이 없어 PENDING 으로 남은 알림 원문의 템플릿 초안을 Claude 로 만들고, 사람에게 추가할지 묻는다 (예 /lg tplok · 아니오 /lg tplno).
 * 원문은 external 이 받으므로 주기적으로 훑는다. 초안이 원문과 맞지 않으면 묻지 않고 원문을 FAILED 로 두고 알린다.
 */
@Component
class LedgerTemplateDraftJob(
    private val templateService: LedgerTemplateService,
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

    /** 초안을 만든 원문 수 (맞지 않아 FAILED 가 된 것 포함) */
    fun draftPending(): Int {
        if (!interpreter.enabled) return 0
        return lock.withLock {
            var done = 0
            for (target in templateService.draftTargets()) {
                val result = withLogFields(LogFields.RAW_MESSAGE_ID to target.rawMessageId) { draft(target) }
                if (result == null) break
                if (result) done++
            }
            done
        }
    }

    /** true: 초안 저장 (또는 FAILED), false: 그 사이 처리돼 저장 안 함, null: 요청 한도 · 설정 오류라 다음 차례에 */
    private fun draft(target: DraftTarget): Boolean? {
        val proposal = try {
            templateService.saveDraft(target.rawMessageId, interpreter.draftTemplate(target.body, target.sender))
        } catch (e: InterpretException) {
            if (e.retryable || e.configError) {
                log.warn { "템플릿 초안 만들기 실패, 다음에 다시: ${e.message}" }
                return null
            }
            log.warn { "템플릿 초안 만들기 포기: ${e.message}" }
            templateService.failDraft(target.rawMessageId, e.message ?: "초안을 만들지 못함")
        } ?: return false

        if (proposal.status == LedgerTemplateProposalStatus.FAILED) notify(proposal.chatId, LedgerTemplateFormats.failed(proposal))
        return true
    }

    /** 만든 초안을 묻는다. 보낸 수 */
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
