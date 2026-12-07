package com.nokchax.toy.common.ledger

import com.nokchax.toy.common.ledger.fx.LedgerFxProperties
import com.nokchax.toy.common.ledger.order.LedgerOrderProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration

/**
 * 가계부 공통 설정을 직접 등록한다. 앱의 @ConfigurationPropertiesScan 에 기대지 않는다
 * (crawl-core 테스트처럼 스캔이 없는 곳에서도 LedgerIngestService 가 뜬다).
 */
@Configuration
@EnableConfigurationProperties(LedgerFxProperties::class, LedgerOrderProperties::class)
class LedgerConfig
