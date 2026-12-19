package com.cip.controlplane.shared.error;

/**
 * One invalid field in a {@code validation-error} problem: the field name and a fixed message, never the rejected
 * value (TS-001-35).
 */
public record FieldError(String field, String message) {
}
