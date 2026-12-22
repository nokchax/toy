package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.stereotype.Component

@Component
class LedgerCategoryTools(
    private val categoryService: LedgerCategoryService,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @McpTool(name = "ledger_categories", description = "가계부 분류 목록 (\"대분류 > 소분류\" 또는 소분류 없는 \"대분류\"). ledger_recategorize 에 이 이름을 그대로 넘긴다")
    fun categories(): List<String> = categoryService.choices(chatId).map { it.label }

    @McpTool(name = "ledger_add_category", description = "분류 추가 (대분류만, 또는 대분류 > 소분류). 바뀐 분류 목록을 돌려준다")
    fun addCategory(
        @McpToolParam(description = "대분류 (예: 식비)") major: String,
        @McpToolParam(description = "소분류 (예: 배달). 없으면 대분류만", required = false) minor: String?,
    ): List<String> {
        categoryService.add(chatId, major, minor)
        return categoryService.list(chatId).map { it.label }
    }

    @McpTool(
        name = "ledger_delete_category",
        description = "분류 삭제. 그 분류의 품목 · 결제는 옮긴다 (소분류 → 같은 대분류의 '기타' 또는 대분류, 대분류 → '기타'). 사람이 지워 달라고 했을 때만 부른다. 옮긴 분류를 돌려준다",
    )
    fun deleteCategory(
        @McpToolParam(description = "대분류") major: String,
        @McpToolParam(description = "소분류. 없으면 대분류 전체", required = false) minor: String?,
    ): String = categoryService.remove(chatId, major, minor).label
}
