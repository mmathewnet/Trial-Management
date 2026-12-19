package com.cip.controlplane.tenant.domain;

/** A status change not allowed by FR-001-3; the API returns 409 {@code invalid-transition}. */
public final class InvalidTransitionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final TenantStatus from;
    private final TenantStatus to;

    InvalidTransitionException(TenantStatus from, TenantStatus to) {
        super("Transition from " + from + " to " + to + " is not allowed");
        this.from = from;
        this.to = to;
    }

    public TenantStatus from() {
        return from;
    }

    public TenantStatus to() {
        return to;
    }
}
