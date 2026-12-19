package com.cip.controlplane.audit.infrastructure;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.cip.controlplane.audit.domain.AuditEvent;
import com.cip.controlplane.audit.domain.AuditEventRepository;

import tools.jackson.databind.json.JsonMapper;

/** Writes {@code control.audit_events} with bound parameters only (plan section 10). */
@Repository
class JdbcAuditEventRepository implements AuditEventRepository {

    private static final String INSERT = """
            INSERT INTO control.audit_events
              (id, occurred_at, actor, actor_realm, actor_ip, tenant_id, action, target, before, after,
               result, request_id, trace_id)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?)
            """;

    private final JdbcClient jdbc;
    private final JsonMapper json;

    JdbcAuditEventRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public void append(AuditEvent event) {
        jdbc.sql(INSERT)
                .params(event.id(), OffsetDateTime.ofInstant(event.occurredAt(), ZoneOffset.UTC), event.actor(),
                        event.actorRealm(), event.actorIp(), event.tenantId(), event.action(), event.target(),
                        toJson(event.before()), toJson(event.after()), event.result(), event.requestId(),
                        event.traceId())
                .update();
    }

    private String toJson(Object value) {
        return value == null ? null : json.writeValueAsString(value);
    }
}
