package com.cip.controlplane.tenant.application;

import java.util.List;

/** One page of tenants; {@code next} is the cursor of the following page, or {@code null} on the last page. */
public record TenantPage(List<TenantSummary> items, String next) {
}
