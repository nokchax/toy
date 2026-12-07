package com.nokchax.toy.common.ledger.category

import com.nokchax.toy.common.domain.ledger.LedgerCategoryEntry
import com.nokchax.toy.common.domain.ledger.LedgerCategoryRepository

/**
 * 테스트용 분류 목록 (V13__ledger_categories_v2.sql 이 운영 DB 에 넣은 것과 같다).
 * 앱은 분류가 없을 때 채우지 않으므로 분류가 필요한 테스트는 이것으로 미리 채운다.
 */
private val TEST_CATEGORIES: List<Pair<String, List<String>>> = listOf(
    "식비" to listOf("외식", "배달", "데이트", "식재료", "간식/카페", "술/회식", "기타"),
    "주거/통신" to listOf("월세", "관리비", "공과금", "통신비", "전세대출 이자"),
    "보험" to emptyList(),
    "생활용품" to listOf("가구/가전", "주방/욕실", "잡화소모", "필기구"),
    "패션/미용" to listOf("의류", "패션잡화", "헤어/뷰티", "세탁비"),
    "건강" to listOf("병원", "약국", "운동", "운동기구", "다이어트"),
    "교육" to listOf("학비", "학원비", "교재비"),
    "육아" to emptyList(),
    "교통/차량" to listOf("대중교통", "택시", "주유", "정비", "렌트", "주차비"),
    "문화생활" to listOf("영화/공연", "도서", "취미", "게임", "어플"),
    "여행" to emptyList(),
    "경조사/모임" to listOf("경조사", "선물", "회비"),
    "용돈" to emptyList(),
    "구독" to emptyList(),
    "기타" to emptyList(),
)

/** 분류를 모두 지우고 chatId 에 테스트용 분류 목록을 채운다 */
fun LedgerCategoryRepository.resetTestCategories(chatId: Long) {
    deleteAll()
    var order = 0
    saveAll(
        TEST_CATEGORIES.flatMap { (major, minors) -> listOf(major to "") + minors.map { major to it } }
            .map { (major, minor) -> LedgerCategoryEntry(chatId, major, minor, ++order) },
    )
}
