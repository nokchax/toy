package com.nokchax.toy.common.domain

import jakarta.persistence.AttributeConverter
import jakarta.persistence.Converter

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
