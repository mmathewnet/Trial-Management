package com.cip.controlplane.provisioning.infrastructure;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

import org.springframework.stereotype.Component;

import com.cip.controlplane.provisioning.application.TenantDdl;
import com.cip.controlplane.provisioning.domain.SchemaIdentifiers;

/**
 * DDL for tenant schemas and roles as {@code cp_provisioner} (plan 002 D6). Every identifier is validated and quoted
 * (constitution 1.4); each statement is safe to run again.
 */
@Component
class JdbcTenantDdl implements TenantDdl {

    /** The data-plane login role (ADR-013); it reaches a tenant schema only through SET LOCAL ROLE (ADR-009). */
    static final String DATA_PLANE_LOGIN = "dp_app";

    private final ProvisioningDatabase database;

    JdbcTenantDdl(ProvisioningDatabase database) {
        this.database = database;
    }

    @Override
    public void createSchema(String schemaName) {
        String schema = SchemaIdentifiers.quoted(schemaName);
        execute("CREATE SCHEMA IF NOT EXISTS " + schema,
                "REVOKE ALL ON SCHEMA " + schema + " FROM PUBLIC");
    }

    @Override
    public void createRoleAndGrants(String schemaName, String roleName) {
        String schema = SchemaIdentifiers.quoted(schemaName);
        String role = SchemaIdentifiers.quoted(roleName);
        String roleLiteral = SchemaIdentifiers.require(roleName);   // validated: only [a-z0-9_]
        execute(
                "DO $$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = '" + roleLiteral + "') THEN "
                        + "CREATE ROLE " + role + " NOLOGIN NOINHERIT; END IF; END $$",
                "GRANT USAGE ON SCHEMA " + schema + " TO " + role,
                "ALTER DEFAULT PRIVILEGES IN SCHEMA " + schema + " GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO " + role,
                "ALTER DEFAULT PRIVILEGES IN SCHEMA " + schema + " GRANT USAGE, SELECT ON SEQUENCES TO " + role,
                "GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA " + schema + " TO " + role,
                "GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA " + schema + " TO " + role,
                "GRANT " + role + " TO " + DATA_PLANE_LOGIN + " WITH INHERIT FALSE, SET TRUE");
    }

    @Override
    public void protectChangelog(String schemaName, String roleName) {
        String schema = SchemaIdentifiers.quoted(schemaName);
        String role = SchemaIdentifiers.quoted(roleName);
        execute("REVOKE ALL ON " + schema + ".databasechangelog, " + schema + ".databasechangeloglock FROM " + role);
    }

    private void execute(String... statements) {
        try (Connection connection = database.connect()) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                for (String sql : statements) {
                    statement.execute(sql);
                }
                connection.commit();
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Tenant DDL failed", e);
        }
    }
}
