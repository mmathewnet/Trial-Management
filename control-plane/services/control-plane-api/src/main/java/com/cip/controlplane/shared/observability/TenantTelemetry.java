package com.cip.controlplane.shared.observability;

import java.time.Duration;
import java.util.UUID;

import org.slf4j.MDC;
import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;

/**
 * Tenant-aware observability (plan section 11, spec 008 FR-008-2). Tags the current span and the log context with
 * {@code tenant_id}, and records the tenant metrics. Labels never carry a tenant name, slug or email.
 */
@Component
public class TenantTelemetry {

    public static final String TENANT_ID = "tenant_id";

    private final MeterRegistry meters;
    private final Tracer tracer;
    private final Timer createTimer;

    public TenantTelemetry(MeterRegistry meters, Tracer tracer) {
        this.meters = meters;
        this.tracer = tracer;
        this.createTimer = Timer.builder("cp.tenant.create")
                .description("Time to create a tenant (AC-001-1)")
                .publishPercentileHistogram()
                .register(meters);
    }

    /** Adds {@code tenant_id} to the current span and to every following log line of this request. */
    public void tagTenant(UUID tenantId) {
        MDC.put(TENANT_ID, tenantId.toString());
        Span span = tracer.currentSpan();
        if (span != null) {
            span.tag(TENANT_ID, tenantId.toString());
        }
    }

    /** Counts a status change; {@code from} is {@code null} for creation. Prometheus: cp_tenant_transitions_total. */
    public void transition(String from, String to) {
        Counter.builder("cp.tenant.transitions")
                .description("Tenant status changes")
                .tag("from", from == null ? "none" : from)
                .tag("to", to)
                .register(meters)
                .increment();
    }

    /** Records how long a create took. Prometheus: cp_tenant_create_seconds. */
    public void createTook(Duration duration) {
        createTimer.record(duration);
    }
}
