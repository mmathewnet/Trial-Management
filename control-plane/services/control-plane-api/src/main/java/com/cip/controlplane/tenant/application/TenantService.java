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

/**
 * Tenant registry use cases (spec 001). Every write runs in one transaction that changes the tenant, writes its
 * history, its audit event and any job, so they succeed or fail together (plan section 6).
 */
@Service
public class TenantService {

    private static final Logger LOG = LoggerFactory.getLogger(TenantService.class);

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
