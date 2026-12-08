package com.nokchax.toy.crawl.config

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling

@Configuration
@EnableConfigurationProperties(CrawlProperties::class)
class CrawlerConfig

@Configuration
@EnableScheduling
@ConditionalOnProperty("toy.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class SchedulingConfig
