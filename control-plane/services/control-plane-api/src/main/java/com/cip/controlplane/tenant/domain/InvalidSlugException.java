package com.cip.controlplane.tenant.domain;

/**
 * A slug was refused. The message never contains the submitted value, so it is safe to log and
 * to return to clients.
 */
public final class InvalidSlugException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Why the slug was refused; the API maps each reason to a problem type. */
    public enum Reason {
        /** Does not match the slug rules of FR-001-1. */
        INVALID_FORMAT,
        /** One of the reserved names of FR-001-2. */
        RESERVED
    }

    private final Reason reason;

    InvalidSlugException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
