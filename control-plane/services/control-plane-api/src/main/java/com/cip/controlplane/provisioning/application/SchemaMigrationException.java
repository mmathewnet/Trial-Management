package com.cip.controlplane.provisioning.application;

/** A tenant schema migration failed; the cause holds the database error (redacted before display, plan 002 D13). */
public class SchemaMigrationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public SchemaMigrationException(String message, Throwable cause) {
        super(message, cause);
    }
}
