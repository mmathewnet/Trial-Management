package com.cip.controlplane.tenant.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.cip.controlplane.tenant.domain.Slug;
import com.cip.controlplane.tenant.domain.SlugTakenException;
import com.cip.controlplane.tenant.domain.Tenant;
import com.cip.controlplane.tenant.domain.TenantRepository;
import com.cip.controlplane.tenant.domain.TenantSearch;
import com.cip.controlplane.tenant.domain.TenantStatus;

/** {@code control.tenants} with bound parameters only (plan section 10). */
@Repository
class JdbcTenantRepository implements TenantRepository {

    private static final String INSERT = """
            INSERT INTO control.tenants
              (id, slug, display_name, plan_code, first_admin_email, status, schema_name, db_role, realm_name,
               subdomain, created_at, created_by, updated_at, version)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private static final String SELECT = """
            SELECT id, slug, display_name, plan_code, first_admin_email, status, created_at, created_by, updated_at,
                   version
            FROM control.tenants
            """;

    private final JdbcClient jdbc;

    JdbcTenantRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(Tenant tenant) {
        Slug slug = tenant.slug();
        try {
            jdbc.sql(INSERT)
                    .params(tenant.id(), slug.value(), tenant.displayName(), tenant.planCode(), tenant.firstAdminEmail(),
                            tenant.status().name(), slug.schemaName(), slug.dbRole(), slug.realmName(), slug.subdomain(),
                            utc(tenant.createdAt()), tenant.createdBy(), utc(tenant.updatedAt()), tenant.version())
                    .update();
        } catch (DuplicateKeyException e) {
            throw new SlugTakenException(e);
        }
    }

    @Override
    public Optional<Tenant> findById(UUID id) {
        return jdbc.sql(SELECT + " WHERE id = ?").param(id).query(JdbcTenantRepository::map).optional();
    }

    @Override
    public Optional<Tenant> findBySlug(Slug slug) {
        return jdbc.sql(SELECT + " WHERE slug = ?").param(slug.value()).query(JdbcTenantRepository::map).optional();
    }

    @Override
    public Optional<Tenant> lockForUpdate(UUID id) {
        // A 64-bit key from the UUID; a rare collision only makes two tenants wait for each other (plan section 14).
        long key = id.getMostSignificantBits() ^ id.getLeastSignificantBits();
        jdbc.sql("SELECT pg_advisory_xact_lock(?)").param(key).query((rs, n) -> 1).list();
        return jdbc.sql(SELECT + " WHERE id = ? FOR UPDATE").param(id).query(JdbcTenantRepository::map).optional();
    }

    @Override
    public void updateStatus(Tenant tenant) {
        int updated = jdbc.sql("""
                UPDATE control.tenants SET status = ?, updated_at = ?, version = version + 1
                WHERE id = ? AND version = ?
                """)
                .params(tenant.status().name(), utc(tenant.updatedAt()), tenant.id(), tenant.version())
                .update();
        if (updated != 1) {
            throw new IllegalStateException("Tenant changed concurrently despite the lock");
        }
    }

    /**
     * Builds the query from fixed SQL fragments only; every value, including the search text, is a bound
     * parameter. LIKE wildcards in the search text are escaped, so it matches literally (TS-001-36).
     */
    @Override
    public List<Tenant> search(TenantSearch search) {
        StringBuilder sql = new StringBuilder(SELECT).append(" WHERE true");
        List<Object> params = new ArrayList<>();
        if (search.status() != null) {
            sql.append(" AND status = ?");
            params.add(search.status().name());
        }
        if (search.query() != null) {
            if (search.isEmailQuery()) {
                sql.append(" AND first_admin_email = lower(?)");
                params.add(search.query());
            } else {
                String prefix = escapeLike(search.query()) + "%";
                sql.append(" AND (slug LIKE ? ESCAPE '\\' OR lower(display_name) LIKE lower(?) ESCAPE '\\')");
                params.add(prefix);
                params.add(prefix);
            }
        }
        if (search.afterCreatedAt() != null) {
            sql.append(" AND (created_at, id) > (?, ?)");
            params.add(utc(search.afterCreatedAt()));
            params.add(search.afterId());
        }
        sql.append(" ORDER BY created_at, id LIMIT ?");
        params.add(search.limit());
        return jdbc.sql(sql.toString()).params(params).query(JdbcTenantRepository::map).list();
    }

    private static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static Tenant map(ResultSet rs, int rowNum) throws SQLException {
        return Tenant.restore(
                rs.getObject("id", UUID.class),
                Slug.of(rs.getString("slug")),
                rs.getString("display_name"),
                rs.getString("plan_code"),
                rs.getString("first_admin_email"),
                TenantStatus.valueOf(rs.getString("status")),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getString("created_by"),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
                rs.getLong("version"));
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
