package com.cip.controlplane.migration.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cip.controlplane.audit.application.AuditEntry;
import com.cip.controlplane.audit.application.AuditRecorder;
import com.cip.controlplane.audit.application.AuditResult;
import com.cip.controlplane.migration.domain.PauseRule;
import com.cip.controlplane.provisioning.application.SchemaMigrator;
import com.cip.controlplane.shared.error.ApiProblemException;
import com.cip.controlplane.shared.error.FieldError;
import com.cip.controlplane.shared.error.ProblemType;
import com.cip.controlplane.shared.error.ResourceNotFoundException;
import com.cip.controlplane.shared.error.ValidationException;
import com.cip.controlplane.shared.security.CurrentActor;

/** Starting, pausing and resuming migration waves (FR-002-6, FR-002-7, plan 002 D10, D11). */
@Service
public class WaveService {

    public static final int DEFAULT_BATCH_SIZE = 50;
    public static final int DEFAULT_PARALLELISM = 5;
    public static final double FAILURE_THRESHOLD = 0.05;

    private static final Logger LOG = LoggerFactory.getLogger(WaveService.class);

    private final WaveRepository waves;
    private final SchemaMigrator migrator;
    private final AuditRecorder audit;
    private final CurrentActor currentActor;
    private final Clock clock;

    public WaveService(WaveRepository waves, SchemaMigrator migrator, AuditRecorder audit, CurrentActor currentActor,
            Clock clock) {
        this.waves = waves;
        this.migrator = migrator;
        this.audit = audit;
        this.currentActor = currentActor;
        this.clock = clock;
    }

    /**
     * Starts a wave to {@code targetVersion}: every live tenant below it, the oldest one as canary (batch 0), the rest in
     * batches. Refused while a tenant is more than one version behind (D10) or another wave is running or paused.
     */
    @Transactional
    public WaveView start(int targetVersion, Integer batchSize, Integer parallelism) {
        int size = batchSize == null ? DEFAULT_BATCH_SIZE : batchSize;
        int parallel = parallelism == null ? DEFAULT_PARALLELISM : parallelism;
        List<FieldError> errors = new ArrayList<>();
        if (!migrator.hasVersion(targetVersion)) {
            errors.add(new FieldError("targetVersion", "is not a version of the tenant changelog"));
        }
        try {
            PauseRule.checkLimits(size, parallel);
        } catch (IllegalArgumentException e) {
            errors.add(new FieldError(size < 1 || size > 500 ? "batchSize" : "parallelism", e.getMessage()));
        }
        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }

        // Checked before anything else: a wave with nothing to migrate is created COMPLETED and would pass the index.
        if (waves.hasActiveWave()) {
            throw new ApiProblemException(ProblemType.WAVE_IN_PROGRESS, "A migration wave is already running or paused.");
        }
        List<WaveRepository.Candidate> live = waves.liveTenants();
        if (live.stream().anyMatch(c -> c.version() < targetVersion - 1)) {
            throw new ApiProblemException(ProblemType.TENANTS_BEHIND,
                    "Some tenants are more than one version behind the target. Migrate them first.",
                    Map.of("targetVersion", targetVersion));
        }
        List<WaveRepository.Item> items = new ArrayList<>();
        int position = 0;
        for (WaveRepository.Candidate c : live) {
            if (c.version() < targetVersion) {
                int batch = position == 0 ? 0 : 1 + (position - 1) / size;
                items.add(new WaveRepository.Item(c.tenantId(), batch, null, "PENDING"));
                position++;
            }
        }
        UUID id = UUID.randomUUID();
        Instant now = clock.instant();
        WaveRepository.WaveRow wave = new WaveRepository.WaveRow(id, targetVersion, items.isEmpty() ? "COMPLETED" : "RUNNING",
                size, parallel, FAILURE_THRESHOLD, null, currentActor.get().id(), now, null, -1);
        try {
            waves.create(wave, items);
        } catch (DuplicateKeyException e) {
            throw new ApiProblemException(ProblemType.WAVE_IN_PROGRESS, "A migration wave is already running or paused.");
        }
        if (items.isEmpty()) {
            waves.setStatus(id, "COMPLETED", null, now);
        }
        audit.record(new AuditEntry("migration.wave.start", "wave/" + id, null, null,
                Map.of("targetVersion", targetVersion, "tenants", items.size()), AuditResult.SUCCESS));
        LOG.info("Migration wave {} to version {} started for {} tenants", id, targetVersion, items.size());
        return view(id);
    }

    @Transactional
    public WaveView pause(UUID id) {
        return change(id, "RUNNING", "PAUSED", "paused by operator", "migration.wave.pause");
    }

    @Transactional
    public WaveView resume(UUID id) {
        return change(id, "PAUSED", "RUNNING", null, "migration.wave.resume");
    }

    @Transactional(readOnly = true)
    public WaveView view(UUID id) {
        WaveRepository.WaveRow w = waves.find(id).orElseThrow(ResourceNotFoundException::new);
        Map<Integer, int[]> counts = new TreeMap<>();
        for (WaveRepository.Item item : waves.items(id)) {
            int[] c = counts.computeIfAbsent(item.batch(), b -> new int[5]);
            c[0]++;
            switch (item.result()) {
                case "PENDING" -> c[1]++;
                case "RUNNING" -> c[2]++;
                case "SUCCEEDED" -> c[3]++;
                default -> c[4]++;
            }
        }
        List<WaveView.Batch> batches = counts.entrySet().stream()
                .map(e -> new WaveView.Batch(e.getKey(), e.getValue()[0], e.getValue()[1], e.getValue()[2],
                        e.getValue()[3], e.getValue()[4]))
                .toList();
        return new WaveView(w.id(), w.targetVersion(), w.status(), w.batchSize(), w.parallelism(), w.failureThreshold(),
                w.pauseReason(), w.createdBy(), w.createdAt(), w.finishedAt(), batches);
    }

    private WaveView change(UUID id, String from, String to, String reason, String action) {
        WaveRepository.WaveRow w = waves.lockForUpdate(id).orElseThrow(ResourceNotFoundException::new);
        if (!from.equals(w.status())) {
            throw new ApiProblemException(ProblemType.INVALID_WAVE_STATE, "The wave's status does not allow this action.",
                    Map.of("currentStatus", w.status()));
        }
        waves.setStatus(id, to, reason, null);
        audit.record(new AuditEntry(action, "wave/" + id, null, Map.of("status", from), Map.of("status", to),
                AuditResult.SUCCESS));
        LOG.info("Migration wave {} {} -> {}", id, from, to);
        return view(id);
    }
}
