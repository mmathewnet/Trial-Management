package com.cip.controlplane.tenant.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.cip.controlplane.audit.application.AuditEntry;
import com.cip.controlplane.audit.application.AuditRecorder;
import com.cip.controlplane.audit.application.AuditResult;
import com.cip.controlplane.job.application.JobLookup;
import com.cip.controlplane.job.application.JobQueue;
import com.cip.controlplane.job.application.JobType;
import com.cip.controlplane.shared.paging.PageCursor;
import com.cip.controlplane.shared.web.EntityTags;
import com.cip.controlplane.shared.error.ApiProblemException;
import com.cip.controlplane.shared.error.FieldError;
import com.cip.controlplane.shared.error.ProblemType;
import com.cip.controlplane.shared.error.ResourceNotFoundException;
import com.cip.controlplane.shared.error.ValidationException;
import com.cip.controlplane.shared.observability.TenantTelemetry;
import com.cip.controlplane.shared.security.CurrentActor;
import com.cip.controlplane.tenant.domain.InvalidSlugException;
import com.cip.controlplane.tenant.domain.InvalidTransitionException;
import com.cip.controlplane.tenant.domain.Slug;
import com.cip.controlplane.tenant.domain.SlugTakenException;
import com.cip.controlplane.tenant.domain.StatusChange;
import com.cip.controlplane.tenant.domain.StatusHistoryRepository;
import com.cip.controlplane.tenant.domain.Tenant;
import com.cip.controlplane.tenant.domain.TenantRepository;
import com.cip.controlplane.tenant.domain.TenantSearch;
import com.cip.controlplane.tenant.domain.TenantStatus;

/**
 * Tenant registry use cases (spec 001). Every write runs in one transaction that changes the tenant, writes its
 * history, its audit event and any job, so they succeed or fail together (plan section 6).
 */
@Service
public class TenantService {

    private static final Logger LOG = LoggerFactory.getLogger(TenantService.class);

    static final int DEFAULT_PAGE_SIZE = 25;
    static final int MAX_PAGE_SIZE = 100;
    static final int MAX_QUERY = 200;

    static final String SLUG_RULE = "must be 3-31 characters: a lowercase letter, then lowercase letters, digits "
            + "or single hyphens, not ending with a hyphen";

    private final TenantRepository tenants;
    private final StatusHistoryRepository history;
    private final AuditRecorder audit;
    private final JobQueue jobs;
    private final JobLookup jobLookup;
    private final CurrentActor currentActor;
    private final TenantProperties properties;
    private final Clock clock;
    private final TenantTelemetry telemetry;
    private final TransactionTemplate transaction;
    private final TransactionTemplate separateTransaction;

    public TenantService(TenantRepository tenants, StatusHistoryRepository history, AuditRecorder audit, JobQueue jobs,
            JobLookup jobLookup, CurrentActor currentActor, TenantProperties properties, Clock clock,
            TenantTelemetry telemetry, PlatformTransactionManager transactionManager) {
        this.tenants = tenants;
        this.history = history;
        this.audit = audit;
        this.jobs = jobs;
        this.jobLookup = jobLookup;
        this.currentActor = currentActor;
        this.properties = properties;
        this.clock = clock;
        this.telemetry = telemetry;
        this.transaction = new TransactionTemplate(transactionManager);
        this.separateTransaction = new TransactionTemplate(transactionManager);
        this.separateTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Creates a tenant in {@code REQUESTED} and enqueues its {@code PROVISION} job (FR-001-1, -2, -4).
     *
     * @throws ValidationException  bad slug format or unknown plan code (422)
     * @throws ApiProblemException  {@code slug-reserved} (422) or {@code slug-taken} (409)
     */
    @Transactional
    public CreatedTenant create(CreateTenantCommand command) {
        long started = System.nanoTime();
        Slug slug = validate(command);
        String actor = currentActor.get().id();
        Instant now = clock.instant();

        Tenant tenant;
        try {
            tenant = Tenant.request(UUID.randomUUID(), slug, command.displayName(), command.planCode(),
                    command.firstAdminEmail(), actor, now);
        } catch (IllegalArgumentException e) {
            // Request validation is at least as strict as the domain; reaching here means a rule drifted.
            LOG.warn("Tenant input refused by the domain after passing request validation");
            throw new ValidationException(List.of(new FieldError("body", "is not valid")));
        }

        telemetry.tagTenant(tenant.id());
        try {
            tenants.insert(tenant);
        } catch (SlugTakenException e) {
            throw new ApiProblemException(ProblemType.SLUG_TAKEN, "This slug is already in use. Choose another.");
        }
        history.append(tenant.creationChange(), MDC.get("request_id"));
        audit.record(new AuditEntry("tenant.create", "tenant/" + tenant.id(), tenant.id(), null, snapshot(tenant),
                AuditResult.SUCCESS));
        UUID jobId = jobs.enqueue(JobType.PROVISION, tenant.id(), Map.of());

        telemetry.transition(null, tenant.status().name());
        telemetry.createTook(java.time.Duration.ofNanos(System.nanoTime() - started));
        LOG.info("Tenant {} created with slug {}", tenant.id(), slug);
        return new CreatedTenant(tenant.id(), jobId, tenant.status().name());
    }

    /** The tenant with its current job (plan section 9). */
    @Transactional(readOnly = true)
    public TenantDetails get(UUID id) {
        return details(tenants.findById(id).orElseThrow(ResourceNotFoundException::new));
    }

    /**
     * The directory entry for the data plane (ADR-010). A slug that is malformed, reserved or unknown is simply
     * not found, so slugs cannot be probed.
     */
    @Transactional(readOnly = true)
    public DirectoryEntry directoryEntry(String slug) {
        Slug parsed;
        try {
            parsed = Slug.of(slug);
        } catch (InvalidSlugException e) {
            throw new ResourceNotFoundException();
        }
        Tenant tenant = tenants.findBySlug(parsed).orElseThrow(ResourceNotFoundException::new);
        Slug s = tenant.slug();
        return new DirectoryEntry(tenant.id(), s.value(), tenant.status().name(), s.schemaName(), s.dbRole(),
                s.realmName());
    }

    /** The directory entry of a tenant by id, including infrastructure names, for provisioning (spec 002). */
    @Transactional(readOnly = true)
    public DirectoryEntry directoryEntry(UUID id) {
        Tenant tenant = tenants.findById(id).orElseThrow(ResourceNotFoundException::new);
        Slug s = tenant.slug();
        return new DirectoryEntry(tenant.id(), s.value(), tenant.status().name(), s.schemaName(), s.dbRole(),
                s.realmName());
    }

    /** {@code ACTIVE → SUSPENDED}: the tenant becomes read-only in the data plane (FR-001-5). */
    public TenantDetails suspend(UUID id, String reason) {
        return suspend(id, reason, OptionalLong.empty());
    }

    /**
     * As {@link #suspend(UUID, String)}, only if the tenant is still at {@code expectedVersion} (spec 010 D8): else
     * 412 {@code precondition-failed} and nothing changes.
     */
    public TenantDetails suspend(UUID id, String reason, OptionalLong expectedVersion) {
        return changeStatus(id, TenantStatus.ACTIVE, TenantStatus.SUSPENDED, reason, "tenant.suspend", expectedVersion);
    }

    /** {@code SUSPENDED → ACTIVE}: writes are allowed again (FR-001-6). */
    public TenantDetails reactivate(UUID id, String reason) {
        return reactivate(id, reason, OptionalLong.empty());
    }

    /** As {@link #reactivate(UUID, String)}, with the version check of {@link #suspend(UUID, String, OptionalLong)}. */
    public TenantDetails reactivate(UUID id, String reason, OptionalLong expectedVersion) {
        return changeStatus(id, TenantStatus.SUSPENDED, TenantStatus.ACTIVE, reason, "tenant.reactivate", expectedVersion);
    }

    /** For spec 002: provisioning starts, or restarts after a failure. */
    public void markProvisioning(UUID id) {
        // From REQUESTED, or from FAILED on retry: the lifecycle table alone decides.
        changeStatus(id, null, TenantStatus.PROVISIONING, null, "tenant.provision");
    }

    /** For spec 002: every provisioning step is done. */
    public void markActive(UUID id) {
        changeStatus(id, TenantStatus.PROVISIONING, TenantStatus.ACTIVE, null, "tenant.activate");
    }

    /** For spec 002: a provisioning step failed. */
    public void markFailed(UUID id, String reason) {
        changeStatus(id, TenantStatus.PROVISIONING, TenantStatus.FAILED, reason, "tenant.fail");
    }

    /**
     * The one way a status changes (FR-001-3, -7; plan section 6). {@code expectedFrom} pins the action to its
     * source status (reactivate is {@code SUSPENDED → ACTIVE} only), or is {@code null} to rely on the lifecycle. Status, history and audit event are written in
     * one transaction under the tenant lock. A transition the lifecycle does not allow rolls back, is audited as
     * {@code DENIED} in a separate transaction, and is answered with 409 {@code invalid-transition}.
     */
    private TenantDetails changeStatus(UUID id, TenantStatus expectedFrom, TenantStatus target, String reason,
            String action) {
        return changeStatus(id, expectedFrom, target, reason, action, OptionalLong.empty());
    }

    private TenantDetails changeStatus(UUID id, TenantStatus expectedFrom, TenantStatus target, String reason,
            String action, OptionalLong expectedVersion) {
        String actor = currentActor.get().id();
        telemetry.tagTenant(id);
        try {
            return transaction.execute(status -> {
                Tenant tenant = tenants.lockForUpdate(id).orElseThrow(ResourceNotFoundException::new);
                // Checked under the row lock, before anything is written: a stale version changes nothing.
                if (expectedVersion.isPresent() && expectedVersion.getAsLong() != tenant.version()) {
                    throw EntityTags.preconditionFailed();
                }
                Map<String, Object> before = snapshot(tenant);
                StatusChange change = expectedFrom == null
                        ? tenant.transitionTo(target, reason, actor, clock.instant())
                        : tenant.transitionFrom(expectedFrom, target, reason, actor, clock.instant());
                tenants.updateStatus(tenant);
                history.append(change, MDC.get("request_id"));
                audit.record(new AuditEntry(action, "tenant/" + id, id, before, snapshot(tenant), AuditResult.SUCCESS));
                telemetry.transition(change.from().name(), change.to().name());
                LOG.info("Tenant {} changed from {} to {}", id, change.from(), change.to());
                // The repository incremented the version on save.
                return details(tenant, tenant.version() + 1);
            });
        } catch (InvalidTransitionException refused) {
            separateTransaction.executeWithoutResult(status -> audit.record(new AuditEntry(action, "tenant/" + id, id,
                    Map.of("status", refused.from().name()), null, AuditResult.DENIED)));
            LOG.warn("Tenant {}: change from {} to {} refused", id, refused.from(), refused.to());
            throw new ApiProblemException(ProblemType.INVALID_TRANSITION,
                    "The tenant's current status does not allow this change.",
                    Map.of("currentStatus", refused.from().name()));
        } catch (IllegalArgumentException invalidReason) {
            throw new ValidationException(List.of(new FieldError("reason", "is required, at most 500 characters")));
        }
    }

    private TenantDetails details(Tenant tenant) {
        return details(tenant, tenant.version());
    }

    private TenantDetails details(Tenant tenant, long version) {
        return new TenantDetails(tenant.id(), tenant.slug().value(), tenant.displayName(), tenant.planCode(),
                tenant.status().name(), tenant.slug().subdomain(), tenant.firstAdminEmail(), tenant.createdAt(),
                tenant.updatedAt(), jobLookup.currentJob(tenant.id()).orElse(null), version);
    }

    /**
     * Searches tenants (plan section 6): slug prefix, display-name prefix ignoring case, or exact admin email;
     * optional status; cursor paging in creation order (D5). Parameters arrive as text so each bad one is named.
     */
    @Transactional(readOnly = true)
    public TenantPage list(String query, String status, String pageSize, String after) {
        List<FieldError> errors = new ArrayList<>();
        String cleanQuery = query == null || query.isBlank() ? null : query.strip();
        if (cleanQuery != null && cleanQuery.length() > MAX_QUERY) {
            errors.add(new FieldError("query", "must be at most " + MAX_QUERY + " characters"));
        }
        TenantStatus statusFilter = null;
        if (status != null) {
            try {
                statusFilter = TenantStatus.valueOf(status);
            } catch (IllegalArgumentException e) {
                errors.add(new FieldError("status", "must be one of REQUESTED, PROVISIONING, ACTIVE, SUSPENDED, FAILED"));
            }
        }
        int size = DEFAULT_PAGE_SIZE;
        if (pageSize != null) {
            try {
                size = Integer.parseInt(pageSize);
            } catch (NumberFormatException e) {
                size = -1;
            }
            if (size < 1 || size > MAX_PAGE_SIZE) {
                errors.add(new FieldError("page[size]", "must be a number from 1 to " + MAX_PAGE_SIZE));
            }
        }
        PageCursor cursor = null;
        if (after != null) {
            cursor = PageCursor.decode(after).orElse(null);
            if (cursor == null) {
                errors.add(new FieldError("page[after]", "is not a valid cursor"));
            }
        }
        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }

        List<Tenant> rows = tenants.search(new TenantSearch(cleanQuery, statusFilter,
                cursor == null ? null : cursor.createdAt(), cursor == null ? null : cursor.id(), size + 1));
        boolean more = rows.size() > size;
        List<Tenant> page = more ? rows.subList(0, size) : rows;
        String next = null;
        if (more) {
            Tenant last = page.get(page.size() - 1);
            next = new PageCursor(last.createdAt(), last.id()).encode();
        }
        return new TenantPage(page.stream().map(TenantService::summary).toList(), next);
    }

    /** The tenant's status history, newest first (FR-001-7). */
    @Transactional(readOnly = true)
    public List<StatusHistoryEntry> history(UUID id) {
        if (tenants.findById(id).isEmpty()) {
            throw new ResourceNotFoundException();
        }
        return history.findByTenant(id).stream()
                .map(c -> new StatusHistoryEntry(c.from() == null ? null : c.from().name(), c.to().name(), c.reason(),
                        c.actor(), c.at()))
                .toList();
    }

    private static TenantSummary summary(Tenant t) {
        return new TenantSummary(t.id(), t.slug().value(), t.displayName(), t.planCode(), t.status().name(),
                t.slug().subdomain(), t.createdAt());
    }

    private Slug validate(CreateTenantCommand command) {
        List<FieldError> errors = new ArrayList<>();
        Slug slug = null;
        try {
            slug = Slug.of(command.slug());
        } catch (InvalidSlugException e) {
            if (e.reason() == InvalidSlugException.Reason.RESERVED) {
                throw new ApiProblemException(ProblemType.SLUG_RESERVED, "This slug is reserved. Choose another.");
            }
            errors.add(new FieldError("slug", SLUG_RULE));
        }
        if (!properties.planCodes().contains(command.planCode())) {
            errors.add(new FieldError("planCode", "must be one of " + String.join(", ", properties.planCodes())));
        }
        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }
        return slug;
    }

    /** Audit state of a tenant. No email: the audit log is searchable by operators (plan D2). */
    private static Map<String, Object> snapshot(Tenant tenant) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("slug", tenant.slug().value());
        state.put("displayName", tenant.displayName());
        state.put("planCode", tenant.planCode());
        state.put("status", tenant.status().name());
        return state;
    }
}
