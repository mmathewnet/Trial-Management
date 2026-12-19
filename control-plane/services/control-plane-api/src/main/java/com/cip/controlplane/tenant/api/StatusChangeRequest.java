package com.cip.controlplane.tenant.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Body of {@code :suspend} and {@code :reactivate}: the reason is required (FR-001-3, plan section 9). */
public record StatusChangeRequest(@NotBlank @Size(max = 500) String reason) {
}
