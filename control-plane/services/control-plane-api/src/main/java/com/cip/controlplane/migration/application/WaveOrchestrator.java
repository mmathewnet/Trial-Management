package com.cip.controlplane.migration.application;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.cip.controlplane.job.application.JobQueue;
import com.cip.controlplane.job.application.JobType;
import com.cip.controlplane.migration.domain.PauseRule;

/**
 * Moves the running wave forward (FR-002-6, FR-002-7, plan 002 D11). Batches run one after another, the canary
 * (batch 0) first. Before a batch starts, the batch before it is judged once by the pause rule; a paused wave that an
 * operator resumes continues past the judged batch. Within a batch at most {@code parallelism} {@code MIGRATE} jobs
 * run at a time. Only one instance works on a wave at a time (row lock, {@code SKIP LOCKED}).
 */
@Component
@ConditionalOnProperty(name = "cp.migration.orchestrator-enabled", havingValue = "true", matchIfMissing = true)
public class WaveOrchestrator {

    private static final Logger LOG = LoggerFactory.getLogger(WaveOrchestrator.class);

    private final WaveRepository waves;
    private final JobQueue queue;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private final TransactionTemplate enqueueTransaction;

    public WaveOrchestrator(WaveRepository waves, JobQueue queue, Clock clock, PlatformTransactionManager tm) {
        this.waves = waves;
        this.queue = queue;
        this.clock = clock;
        this.transaction = new TransactionTemplate(tm);
        this.enqueueTransaction = new TransactionTemplate(tm);
        this.enqueueTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Scheduled(fixedDelayString = "${cp.migration.orchestrator-interval:1s}")
    public void tick() {
        transaction.executeWithoutResult(status -> waves.lockRunning().ifPresent(this::advance));
    }

    private void advance(WaveRepository.WaveRow wave) {
        List<WaveRepository.Item> items = waves.items(wave.id());
        Optional<Integer> open = items.stream()
                .filter(i -> "PENDING".equals(i.result()) || "RUNNING".equals(i.result()))
                .map(WaveRepository.Item::batch).min(Integer::compare);
        if (open.isEmpty()) {
            waves.setStatus(wave.id(), "COMPLETED", null, clock.instant());
            LOG.info("Migration wave {} completed", wave.id());
            return;
        }
        int current = open.get();
        int previous = current - 1;
        if (previous > wave.checkedBatch() && notStarted(items, current)) {
            waves.setCheckedBatch(wave.id(), previous);
            if (pause(wave, items, previous)) {
                return;
            }
        }
        List<WaveRepository.Item> batch = items.stream().filter(i -> i.batch() == current).toList();
        long running = batch.stream().filter(i -> "RUNNING".equals(i.result())).count();
        for (WaveRepository.Item item : batch) {
            if (running >= wave.parallelism()) {
                break;
            }
            if ("PENDING".equals(item.result()) && item.jobId() == null && enqueue(wave, item)) {
                running++;
            }
        }
    }

    /** Applies the pause rule to a finished batch; true if the wave was paused. */
    private boolean pause(WaveRepository.WaveRow wave, List<WaveRepository.Item> items, int batch) {
        List<WaveRepository.Item> finished = items.stream().filter(i -> i.batch() == batch).toList();
        int failed = (int) finished.stream().filter(i -> "FAILED".equals(i.result())).count();
        boolean last = items.stream().noneMatch(i -> i.batch() > batch);
        if (!PauseRule.shouldPause(batch, failed, finished.size(), wave.failureThreshold(), last)) {
            return false;
        }
        String reason = batch == 0 ? "canary failed" : "failure threshold exceeded";
        waves.setStatus(wave.id(), "PAUSED", reason, null);
        LOG.error("Migration wave {} paused after batch {}: {} ({} of {} failed)", wave.id(), batch, reason, failed,
                finished.size());
        return true;
    }

    private static boolean notStarted(List<WaveRepository.Item> items, int batch) {
        return items.stream().filter(i -> i.batch() == batch).allMatch(i -> i.jobId() == null);
    }

    private boolean enqueue(WaveRepository.WaveRow wave, WaveRepository.Item item) {
        try {
            enqueueTransaction.executeWithoutResult(s -> {
                var jobId = queue.enqueue(JobType.MIGRATE, item.tenantId(),
                        Map.of("waveId", wave.id().toString(), "targetVersion", wave.targetVersion()));
                waves.startItem(wave.id(), item.tenantId(), jobId);
            });
            return true;
        } catch (DataIntegrityViolationException e) {
            // The tenant has another active job; its migration is tried again on a later tick.
            LOG.warn("Tenant {} busy; its migration waits", item.tenantId());
            return false;
        }
    }
}
