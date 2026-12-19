package com.cip.controlplane.audit.application;

/** Outcome of an audited action (spec 009 FR-009-1). */
public enum AuditResult {
    /** The action was carried out. */
    SUCCESS,
    /** The action was refused, for example an invalid status change (plan section 6). */
    DENIED,
    /** The action was attempted and failed. */
    FAILED
}
