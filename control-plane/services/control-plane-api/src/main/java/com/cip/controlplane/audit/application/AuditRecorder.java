package com.cip.controlplane.audit.application;

import java.time.Clock;
import java.util.UUID;

import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.cip.controlplane.audit.domain.AuditEvent;
import com.cip.controlplane.audit.domain.AuditEventRepository;
import com.cip.controlplane.shared.security.Actor;
import com.cip.controlplane.shared.security.CurrentActor;

/**
 * Writes audit events (constitution 4.1, spec 009 FR-009-1). An event is written only inside the caller's
 * transaction ({@link Propagation#MANDATORY}), so a change and its event commit or roll back together
 * (FR-009-2); calling it outside a transaction is a programming error and fails.
 */
@Service
public class AuditRecorder {

    private final AuditEventRepository repository;
    private final CurrentActor currentActor;
    private final Clock clock;

    public AuditRecorder(AuditEventRepository repository, CurrentActor currentActor, Clock clock) {
        this.repository = repository;
        this.currentActor = currentActor;
        this.clock = clock;
    }

    /** Records the entry and returns the event id. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID record(AuditEntry entry) {
        Actor actor = currentActor.get();
        AuditEvent event = new AuditEvent(UUID.randomUUID(), clock.instant(), actor.id(), actor.realm(), actor.ip(),
                entry.tenantId(), entry.action(), entry.target(), entry.before(), entry.after(),
                entry.result().name(), MDC.get("request_id"), MDC.get("trace_id"));
        repository.append(event);
        return event.id();
    }
}
