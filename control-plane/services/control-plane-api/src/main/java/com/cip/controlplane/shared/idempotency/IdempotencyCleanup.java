package com.cip.controlplane.shared.idempotency;

import java.time.Clock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Deletes expired idempotency keys every hour (plan section 5). Safe to run on every instance at once. */
@Component
public class IdempotencyCleanup {

    private static final Logger LOG = LoggerFactory.getLogger(IdempotencyCleanup.class);

    private final IdempotencyKeyStore store;
    private final Clock clock;

    IdempotencyCleanup(IdempotencyKeyStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    /** Returns the number of keys deleted. */
    @Scheduled(cron = "${cp.idempotency.cleanup-cron:0 0 * * * *}")
    @Transactional
    public int deleteExpired() {
        int deleted = store.deleteExpired(clock.instant());
        LOG.info("Deleted {} expired idempotency keys", deleted);
        return deleted;
    }
}
