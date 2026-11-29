package com.nokchax.toy.common.domain

import jakarta.persistence.AttributeConverter
import jakarta.persistence.Converter

/**
 * DB 의 불린 값은 'TRUE' / 'FALSE' 문자열로 저장한다. 모든 Boolean 속성에 자동으로 적용된다.
 * 컬럼은 varchar(5) + check (col in ('TRUE', 'FALSE')) 로 만든다.
 */
@Converter(autoApply = true)
class BooleanTextConverter : AttributeConverter<Boolean, String> {

    override fun convertToDatabaseColumn(attribute: Boolean?): String? = attribute?.let { if (it) TRUE else FALSE }

    override fun convertToEntityAttribute(dbData: String?): Boolean? = when (dbData) {
        null -> null
        TRUE -> true
        FALSE -> false
        else -> error("불린 컬럼 값은 $TRUE 또는 $FALSE 여야 함: $dbData")
    }

    companion object {
        const val TRUE = "TRUE"
        const val FALSE = "FALSE"
    }
}
