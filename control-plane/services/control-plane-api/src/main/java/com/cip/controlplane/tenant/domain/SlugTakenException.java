package com.cip.controlplane.tenant.domain;

/** The slug, or a name derived from it, already belongs to another tenant (FR-001-1, unique constraints). */
public final class SlugTakenException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public SlugTakenException(Throwable cause) {
        super("Slug or derived name already in use", cause);
    }
}
