package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandHandler
import com.nokchax.toy.bot.command.SubCommand
import com.nokchax.toy.bot.command.SubCommandsOf
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.bot.command.enumArg
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.query.LedgerQueryService
import org.springframework.stereotype.Component

@Component
@SubCommandsOf("ledger")
class LedgerRawMessageHandler(
    private val queryService: LedgerQueryService,
    private val ingestService: LedgerIngestService,
) : CommandHandler {

    @SubCommand("raw", usage = RAW_USAGE, description = "폰에서 받은 알림 원문 최근 10건 (파서가 못 읽은 것은 FAILED)")
    fun raw(request: BotRequest): TextResponse {
        val status = request.enumArg<LedgerParseStatus>(0, RAW_USAGE)
        return TextResponse(LedgerListFormats.rawMessages(queryService.rawMessages(request.chatId, status), status, RAW_LIMIT))
    }

    @SubCommand("rawadd", usage = RAW_ADD_USAGE, description = "폰이 못 보낸 알림 원문 넣기 (결제면 결제가 되고, 아니면 원문만 남는다)")
    fun rawAdd(request: BotRequest): TextResponse {
        val raw = ingestService.addRawMessage(request.chatId, request.option("app"), request.rest(0, RAW_ADD_USAGE), request.option("at"))
        return TextResponse("📨 원문을 넣었다옹\n\n${LedgerListFormats.rawMessage(raw)}")
    }

    companion object {
        private const val RAW_LIMIT = 10
        private const val RAW_USAGE = "/ledger raw [FAILED|IGNORED|PARSED|PENDING|DISMISSED]"
        private const val RAW_ADD_USAGE = "/ledger rawadd [-at \"12-03 06:00\"] [-app 앱] <알림 내용> (예: /lg rawadd -at \"12-03 06:00\" -app SOL 출금 50,000원 입출금(1234))"
    }
}
