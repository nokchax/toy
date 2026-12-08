package com.nokchax.toy.common.ledger

import com.nokchax.toy.common.ledger.fx.LedgerFxProperties
import com.nokchax.toy.common.ledger.order.LedgerOrderProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration

@Configuration
@EnableConfigurationProperties(LedgerFxProperties::class, LedgerOrderProperties::class)
class LedgerConfig
