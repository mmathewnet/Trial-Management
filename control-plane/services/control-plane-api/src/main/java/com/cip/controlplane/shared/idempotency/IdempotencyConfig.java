package com.cip.controlplane.shared.idempotency;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Binds {@link IdempotencyProperties} and turns on scheduling for {@link IdempotencyCleanup}. */
@Configuration
@EnableScheduling
@EnableConfigurationProperties(IdempotencyProperties.class)
class IdempotencyConfig {
}
