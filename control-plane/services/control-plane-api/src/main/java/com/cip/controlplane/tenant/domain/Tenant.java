package com.cip.controlplane.tenant.domain;

import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * A tenant in the control-plane registry (spec 001). The status changes only through
 * {@link #transitionTo}, which enforces the lifecycle of {@link TenantStatus}.
 */
public final class Tenant {

    static final int MAX_DISPLAY_NAME = 200;
    static final int MAX_PLAN_CODE = 50;
    static final int MAX_EMAIL = 320;
    static final int MAX_ACTOR = 200;
    static final int MAX_REASON = 500;

    private final UUID id;
    private final Slug slug;
    private final String displayName;
    private final String planCode;
    private final String firstAdminEmail;
    private final Instant createdAt;
    private final String createdBy;
    private final long version;
    private TenantStatus status;
    private Instant updatedAt;

    private Tenant(UUID id, Slug slug, String displayName, String planCode, String firstAdminEmail,
                   TenantStatus status, Instant createdAt, String createdBy, Instant updatedAt, long version) {
        this.id = Objects.requireNonNull(id, "id");
        this.slug = Objects.requireNonNull(slug, "slug");
        this.displayName = requireText(displayName, MAX_DISPLAY_NAME, "displayName");
        this.planCode = requireText(planCode, MAX_PLAN_CODE, "planCode");
        this.firstAdminEmail = normaliseEmail(firstAdminEmail);
        this.status = Objects.requireNonNull(status, "status");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.createdBy = requireText(createdBy, MAX_ACTOR, "createdBy");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
        this.version = version;
    }

    /** A new tenant request (FR-001-4): starts in {@code REQUESTED}. */
    public static Tenant request(UUID id, Slug slug, String displayName, String planCode, String firstAdminEmail,
                                 String actor, Instant now) {
        return new Tenant(id, slug, displayName, planCode, firstAdminEmail, TenantStatus.REQUESTED, now, actor,
            now, 0);
    }

    /** Rebuilds a stored tenant; for repositories only. */
    public static Tenant restore(UUID id, Slug slug, String displayName, String planCode, String firstAdminEmail,
                                 TenantStatus status, Instant createdAt, String createdBy, Instant updatedAt,
                                 long version) {
        return new Tenant(id, slug, displayName, planCode, firstAdminEmail, status, createdAt, createdBy,
            updatedAt, version);
    }

    /** The {@code NULL -> REQUESTED} history entry written when the tenant is created (FR-001-7). */
    public StatusChange creationChange() {
        return new StatusChange(id, null, TenantStatus.REQUESTED, null, createdBy, createdAt);
    }

    /**
     * Moves the tenant to {@code target}.
     *
     * @throws InvalidTransitionException if FR-001-3 does not allow it; the tenant is unchanged
     * @throws IllegalArgumentException   if a suspend or reactivate has no reason, or any reason is too long
     */
    public StatusChange transitionTo(TenantStatus target, String reason, String actor, Instant now) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(now, "now");
        requireText(actor, MAX_ACTOR, "actor");
        if (!status.canTransitionTo(target)) {
            throw new InvalidTransitionException(status, target);
        }
        String checkedReason = checkReason(target, reason);

        StatusChange change = new StatusChange(id, status, target, checkedReason, actor, now);
        status = target;
        updatedAt = now;
        return change;
    }

    /** Suspend and reactivate need a reason (FR-001-3); other reasons are optional. */
    /**
     * Like {@link #transitionTo}, but only from {@code expectedFrom}. An action such as "reactivate" means
     * {@code SUSPENDED → ACTIVE} only, although {@code PROVISIONING → ACTIVE} is also a legal transition.
     */
    public StatusChange transitionFrom(TenantStatus expectedFrom, TenantStatus target, String reason, String actor,
                                       Instant now) {
        Objects.requireNonNull(expectedFrom, "expectedFrom");
        if (status != expectedFrom) {
            throw new InvalidTransitionException(status, target);
        }
        return transitionTo(target, reason, actor, now);
    }

    private String checkReason(TenantStatus target, String reason) {
        boolean required = target == TenantStatus.SUSPENDED || status == TenantStatus.SUSPENDED;
        if (reason == null || reason.isBlank()) {
            if (required) {
                throw new IllegalArgumentException("A reason is required");
            }
            return null;
        }
        if (reason.length() > MAX_REASON) {
            throw new IllegalArgumentException("Reason must be at most " + MAX_REASON + " characters");
        }
        return reason.strip();
    }

    private static String requireText(String value, int max, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        if (value.length() > max) {
            throw new IllegalArgumentException(field + " must be at most " + max + " characters");
        }
        return value.strip();
    }

    /** Basic shape check only; full format validation happens at the API boundary. Never echoes the value. */
    private static String normaliseEmail(String email) {
        String value = requireText(email, MAX_EMAIL, "firstAdminEmail").toLowerCase(Locale.ROOT);
        int at = value.indexOf('@');
        if (at < 1 || at != value.lastIndexOf('@') || at == value.length() - 1) {
            throw new IllegalArgumentException("firstAdminEmail is not a valid email address");
        }
        return value;
    }

    public UUID id() {
        return id;
    }

    public Slug slug() {
        return slug;
    }

    public String displayName() {
        return displayName;
    }

    public String planCode() {
        return planCode;
    }

    public String firstAdminEmail() {
        return firstAdminEmail;
    }

    public TenantStatus status() {
        return status;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public String createdBy() {
        return createdBy;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    /** Optimistic-lock version as loaded; the repository increments it on save. */
    public long version() {
        return version;
    }

    @Override
    public String toString() {
        // No email: personal data never goes to logs (constitution 4.4).
        return "Tenant[id=" + id + ", slug=" + slug + ", status=" + status + "]";
    }
}
