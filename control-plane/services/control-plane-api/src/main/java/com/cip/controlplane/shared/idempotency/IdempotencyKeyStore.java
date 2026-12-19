package com.cip.controlplane.shared.idempotency;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** {@code control.idempotency_keys}, with bound parameters only. */
@Repository
class IdempotencyKeyStore {

    record StoredKey(String requestHash, String state, Integer responseStatus, String responseBody) {
    }

    private final JdbcClient jdbc;

    IdempotencyKeyStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Claims the key for a new request. An expired key, or one abandoned while {@code IN_PROGRESS}, is replaced.
     *
     * @return {@code true} if this request now owns the key; {@code false} if another request already does
     */
    boolean claim(String caller, String key, String requestHash, Instant now, Instant expiresAt,
            Instant abandonedBefore) {
        jdbc.sql("""
                DELETE FROM control.idempotency_keys
                WHERE caller = ? AND key = ? AND (expires_at <= ? OR (state = 'IN_PROGRESS' AND created_at < ?))
                """)
                .params(caller, key, utc(now), utc(abandonedBefore))
                .update();
        int inserted = jdbc.sql("""
                INSERT INTO control.idempotency_keys (caller, key, request_hash, state, created_at, expires_at)
                VALUES (?, ?, ?, 'IN_PROGRESS', ?, ?)
                ON CONFLICT (caller, key) DO NOTHING
                """)
                .params(caller, key, requestHash, utc(now), utc(expiresAt))
                .update();
        return inserted == 1;
    }

    Optional<StoredKey> find(String caller, String key) {
        return jdbc.sql("""
                SELECT request_hash, state, response_status, response_body::text AS response_body
                FROM control.idempotency_keys WHERE caller = ? AND key = ?
                """)
                .params(caller, key)
                .query((rs, n) -> new StoredKey(rs.getString("request_hash"), rs.getString("state"),
                        (Integer) rs.getObject("response_status"), rs.getString("response_body")))
                .optional();
    }

    void complete(String caller, String key, int status, String body) {
        jdbc.sql("""
                UPDATE control.idempotency_keys SET state = 'DONE', response_status = ?, response_body = ?::jsonb
                WHERE caller = ? AND key = ?
                """)
                .params(status, body, caller, key)
                .update();
    }

    void release(String caller, String key) {
        jdbc.sql("DELETE FROM control.idempotency_keys WHERE caller = ? AND key = ?").params(caller, key).update();
    }

    int deleteExpired(Instant now) {
        return jdbc.sql("DELETE FROM control.idempotency_keys WHERE expires_at <= ?").param(utc(now)).update();
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
