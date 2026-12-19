package com.cip.controlplane.tenant.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cip.controlplane.audit.application.AuditEntry;
import com.cip.controlplane.audit.application.AuditRecorder;
import com.cip.controlplane.audit.application.AuditResult;
import com.cip.controlplane.job.application.JobLookup;
import com.cip.controlplane.job.application.JobQueue;
import com.cip.controlplane.job.application.JobType;
import com.cip.controlplane.shared.error.ApiProblemException;
import com.cip.controlplane.shared.error.FieldError;
import com.cip.controlplane.shared.error.ProblemType;
import com.cip.controlplane.shared.error.ResourceNotFoundException;
import com.cip.controlplane.shared.error.ValidationException;
import com.cip.controlplane.shared.security.CurrentActor;
import com.cip.controlplane.tenant.domain.InvalidSlugException;
import com.cip.controlplane.tenant.domain.Slug;
import com.cip.controlplane.tenant.domain.SlugTakenException;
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

    public TenantService(TenantRepository tenants, StatusHistoryRepository history, AuditRecorder audit, JobQueue jobs,
            JobLookup jobLookup, CurrentActor currentActor, TenantProperties properties, Clock clock) {
        this.tenants = tenants;
        this.history = history;
        this.audit = audit;
        this.jobs = jobs;
        this.jobLookup = jobLookup;
        this.currentActor = currentActor;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * Creates a tenant in {@code REQUESTED} and enqueues its {@code PROVISION} job (FR-001-1, -2, -4).
     *
     * @throws ValidationException  bad slug format or unknown plan code (422)
     * @throws ApiProblemException  {@code slug-reserved} (422) or {@code slug-taken} (409)
     */
    @Transactional
    public CreatedTenant create(CreateTenantCommand command) {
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

        try {
            tenants.insert(tenant);
        } catch (SlugTakenException e) {
            throw new ApiProblemException(ProblemType.SLUG_TAKEN, "This slug is already in use. Choose another.");
        }
        history.append(tenant.creationChange(), MDC.get("request_id"));
        audit.record(new AuditEntry("tenant.create", "tenant/" + tenant.id(), tenant.id(), null, snapshot(tenant),
                AuditResult.SUCCESS));
        UUID jobId = jobs.enqueue(JobType.PROVISION, tenant.id(), Map.of());

        LOG.info("Tenant {} created with slug {}", tenant.id(), slug);
        return new CreatedTenant(tenant.id(), jobId, tenant.status().name());
    }

    /** The tenant with its current job (plan section 9). */
    @Transactional(readOnly = true)
    public TenantDetails get(UUID id) {
        Tenant tenant = tenants.findById(id).orElseThrow(ResourceNotFoundException::new);
        return new TenantDetails(tenant.id(), tenant.slug().value(), tenant.displayName(), tenant.planCode(),
                tenant.status().name(), tenant.slug().subdomain(), tenant.firstAdminEmail(), tenant.createdAt(),
                tenant.updatedAt(), jobLookup.currentJob(id).orElse(null));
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
