package com.cip.controlplane.provisioning.infrastructure;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.cip.controlplane.provisioning.application.SchemaMigrationException;
import com.cip.controlplane.provisioning.application.SchemaMigrator;
import com.cip.controlplane.provisioning.domain.SchemaIdentifiers;
import com.cip.tenantschema.TenantChangelog;

import liquibase.Scope;
import liquibase.command.CommandScope;
import liquibase.command.core.UpdateToTagCommandStep;
import liquibase.command.core.helpers.DbUrlConnectionArgumentsCommandStep;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import liquibase.ui.LoggerUIService;

/**
 * Runs the tenant track on one schema as {@code cp_provisioner} (plan 002 D4, D5, D9): Liquibase
 * {@code update-to-tag v<N>}, with its own {@code databasechangelog} in the tenant schema (FR-002-5), a lock
 * timeout so a migration never blocks users for long, and release of a changelog lock left by a crashed run.
 */
@Component
public class LiquibaseSchemaMigrator implements SchemaMigrator {

    private static final Logger LOG = LoggerFactory.getLogger(LiquibaseSchemaMigrator.class);
    private static final String REFERENCE = "reference";

    private final ProvisioningDatabase database;
    private final TenantChangelog changelog;
    private final Duration lockTimeout;
    private final Duration statementTimeout;
    private final Duration staleLockAfter;

    @Autowired
    public LiquibaseSchemaMigrator(ProvisioningDatabase database, TenantChangelog changelog,
            ProvisioningProperties properties) {
        this(database, changelog, properties.lockTimeout(), properties.statementTimeout(), properties.staleLockAfter());
    }

    LiquibaseSchemaMigrator(ProvisioningDatabase database, TenantChangelog changelog, Duration lockTimeout,
            Duration statementTimeout, Duration staleLockAfter) {
        this.database = database;
        this.changelog = changelog;
        this.lockTimeout = lockTimeout;
        this.statementTimeout = statementTimeout;
        this.staleLockAfter = staleLockAfter;
    }

    @Override
    public int latestVersion() {
        return changelog.latestVersion();
    }

    @Override
    public boolean hasVersion(int version) {
        return changelog.contains(version);
    }

    @Override
    public void migrate(String schemaName, int version) {
        run(schemaName, version, "!" + REFERENCE);
    }

    @Override
    public void loadReferenceData(String schemaName, int version) {
        run(schemaName, version, REFERENCE);
    }

    private void run(String schemaName, int version, String contexts) {
        String schema = SchemaIdentifiers.require(schemaName);
        if (!changelog.contains(version)) {
            throw new IllegalArgumentException("Tenant version " + version + " is not in the changelog");
        }
        try (Connection connection = database.connect()) {
            prepare(connection, schema);
            Database liquibaseDb = DatabaseFactory.getInstance()
                    .findCorrectDatabaseImplementation(new JdbcConnection(connection));
            liquibaseDb.setDefaultSchemaName(schema);
            liquibaseDb.setLiquibaseSchemaName(schema);
            // Liquibase's console output (errors on stderr) names the schema: send it to its logger, which is off
            // (application.yml). Failures still reach the job runner as exceptions, logged redacted (plan 002 D13).
            Map<String, Object> scope = Map.of(
                    Scope.Attr.resourceAccessor.name(), new ClassLoaderResourceAccessor(getClass().getClassLoader()),
                    Scope.Attr.ui.name(), new LoggerUIService(),
                    "liquibase.analytics.enabled", false);
            Scope.child(scope, () -> new CommandScope(UpdateToTagCommandStep.COMMAND_NAME)
                    .addArgumentValue(DbUrlConnectionArgumentsCommandStep.DATABASE_ARG, liquibaseDb)
                    .addArgumentValue(UpdateToTagCommandStep.CHANGELOG_FILE_ARG, changelog.masterPath())
                    .addArgumentValue(UpdateToTagCommandStep.TAG_ARG, TenantChangelog.tag(version))
                    .addArgumentValue(UpdateToTagCommandStep.CONTEXTS_ARG, contexts)
                    .execute());
        } catch (Exception e) {
            throw new SchemaMigrationException("Tenant schema migration to version " + version + " failed", e);
        }
    }

    /** Session timeouts for this fresh connection, and release of a changelog lock left by a crashed run. */
    private void prepare(Connection connection, String schema) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("SET lock_timeout = '" + lockTimeout.toMillis() + "ms'");
            statement.execute("SET statement_timeout = '" + statementTimeout.toMillis() + "ms'");
            String lockTable = SchemaIdentifiers.quoted(schema) + ".databasechangeloglock";
            try (var rs = statement.executeQuery("SELECT to_regclass('" + schema + ".databasechangeloglock') IS NOT NULL")) {
                rs.next();
                if (!rs.getBoolean(1)) {
                    return;
                }
            }
            int released = statement.executeUpdate("UPDATE " + lockTable
                    + " SET locked = false, lockgranted = NULL, lockedby = NULL"
                    + " WHERE locked AND lockgranted < localtimestamp - interval '" + staleLockAfter.toSeconds() + " seconds'");
            if (released > 0) {
                LOG.warn("Released a stale Liquibase lock in a tenant schema");
            }
        }
    }
}
