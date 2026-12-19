package com.cip.controlplane.shared.idempotency;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Idempotency-key settings (FR-001-8, plan section 7).
 *
 * @param ttl               how long a key and its answer are kept
 * @param inProgressTimeout after this, a key still {@code IN_PROGRESS} is treated as abandoned (its request died)
 */
@ConfigurationProperties("cp.idempotency")
public record IdempotencyProperties(
        @DefaultValue("24h") Duration ttl,
        @DefaultValue("5m") Duration inProgressTimeout) {
}
