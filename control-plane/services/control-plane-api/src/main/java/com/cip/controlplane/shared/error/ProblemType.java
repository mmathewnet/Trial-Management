package com.cip.controlplane.shared.error;

import java.net.URI;

/**
 * Every problem type the control-plane API returns (RFC 9457, plan section 9). The {@code type} member of a
 * problem is {@code /problems/<slug>}. Titles are fixed per type and never contain request data.
 */
public enum ProblemType {

    // Generic (task T06)
    VALIDATION_ERROR("validation-error", 422, "Request is not valid"),
    NOT_FOUND("not-found", 404, "Resource not found"),
    METHOD_NOT_ALLOWED("method-not-allowed", 405, "Method not allowed"),
    NOT_ACCEPTABLE("not-acceptable", 406, "Response format not available"),
    UNSUPPORTED_MEDIA_TYPE("unsupported-media-type", 415, "Content type not supported"),
    PAYLOAD_TOO_LARGE("payload-too-large", 413, "Request body too large"),
    UNAUTHENTICATED("unauthenticated", 401, "Authentication required"),
    FORBIDDEN("forbidden", 403, "Not allowed"),
    SERVICE_UNAVAILABLE("service-unavailable", 503, "Service temporarily unavailable"),
    INTERNAL_ERROR("internal-error", 500, "Internal error"),

    // Tenant registry (spec 001)
    SLUG_TAKEN("slug-taken", 409, "Slug already in use"),
    SLUG_RESERVED("slug-reserved", 422, "Slug is reserved"),
    INVALID_TRANSITION("invalid-transition", 409, "Status change not allowed"),
    PRECONDITION_FAILED("precondition-failed", 412, "Resource changed since it was read"),
    REQUEST_IN_PROGRESS("request-in-progress", 409, "Request with this idempotency key is in progress"),
    IDEMPOTENCY_KEY_REUSED("idempotency-key-reused", 422, "Idempotency key reused with a different request"),

    // Jobs and migrations (spec 002)
    JOB_IN_PROGRESS("job-in-progress", 409, "Another job is running for this tenant"),
    INVALID_JOB_STATE("invalid-job-state", 409, "Job status does not allow this action"),
    TENANTS_BEHIND("tenants-behind", 409, "Tenants are more than one version behind"),
    WAVE_IN_PROGRESS("wave-in-progress", 409, "A migration wave is already in progress"),
    INVALID_WAVE_STATE("invalid-wave-state", 409, "Wave status does not allow this action");

    private static final String BASE = "/problems/";

    private final String slug;
    private final int status;
    private final String title;

    ProblemType(String slug, int status, String title) {
        this.slug = slug;
        this.status = status;
        this.title = title;
    }

    public String slug() {
        return slug;
    }

    public URI uri() {
        return URI.create(BASE + slug);
    }

    public int status() {
        return status;
    }

    public String title() {
        return title;
    }

    /** The generic type for an HTTP status raised by the framework rather than by our code. */
    public static ProblemType forStatus(int status) {
        return switch (status) {
            case 400, 422 -> VALIDATION_ERROR;
            case 401 -> UNAUTHENTICATED;
            case 403 -> FORBIDDEN;
            case 404 -> NOT_FOUND;
            case 405 -> METHOD_NOT_ALLOWED;
            case 406 -> NOT_ACCEPTABLE;
            case 413 -> PAYLOAD_TOO_LARGE;
            case 415 -> UNSUPPORTED_MEDIA_TYPE;
            case 503 -> SERVICE_UNAVAILABLE;
            default -> status >= 400 && status < 500 ? VALIDATION_ERROR : INTERNAL_ERROR;
        };
    }
}
