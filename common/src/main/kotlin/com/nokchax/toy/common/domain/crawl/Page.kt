package com.nokchax.toy.common.domain.crawl

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table

@Entity
@Table(name = "pages")
class Page(
    @Column(nullable = false, length = 2048)
    val url: String,
) : BaseEntity()
