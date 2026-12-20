package com.cip.controlplane.support;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HexFormat;
import java.util.Map;

import org.testcontainers.containers.Container.ExecResult;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * One PostgreSQL container per test JVM, bootstrapped by the same script operators run in production
 * ({@code local/db/bootstrap.sql}, ADR-013). Role passwords are random per run, so no secret is in the code.
 *
 * <p>Spec 001, task T02.
 */
public final class PostgresTestDatabase {

    /** Keep in step with {@code local/docker-compose.yml}. */
    private static final String IMAGE = "postgres:17.12-alpine";

    public static final String DATABASE = "ctms";

    private static final Map<String, String> PASSWORDS = Map.of(
            "cp_migrator", randomPassword(),
            "cp_app", randomPassword(),
            "cp_provisioner", randomPassword(),
            "dp_app", randomPassword());

    private static final PostgreSQLContainer CONTAINER = start();

    /**
     * Pooled superuser connections for test fixtures and checks. Opening a new connection for every check (tests
     * poll while jobs run) overwhelms Docker Desktop's port forwarding on Windows.
     */
    private static final HikariDataSource SUPERUSER_POOL = superuserPool();

    private PostgresTestDatabase() {
    }

    private static PostgreSQLContainer start() {
        Path bootstrapDir = Path.of(System.getProperty("ctms.bootstrapDir", "../../local/db")).toAbsolutePath().normalize();
        if (!Files.isRegularFile(bootstrapDir.resolve("bootstrap.sql"))) {
            throw new IllegalStateException("Bootstrap script not found in " + bootstrapDir);
        }

        PostgreSQLContainer container = new PostgreSQLContainer(DockerImageName.parse(IMAGE))
                // The superuser connects to the maintenance database; bootstrap.sql creates "ctms".
                .withDatabaseName("postgres")
                .withCopyFileToContainer(
                        MountableFile.forHostPath(bootstrapDir.resolve("bootstrap.sql")), "/bootstrap/bootstrap.sql")
                .withCopyFileToContainer(
                        MountableFile.forHostPath(bootstrapDir.resolve("init/01-bootstrap.sh"), 0755),
                        "/docker-entrypoint-initdb.d/01-bootstrap.sh")
                .withEnv("CP_MIGRATOR_PASSWORD", PASSWORDS.get("cp_migrator"))
                .withEnv("CP_APP_PASSWORD", PASSWORDS.get("cp_app"))
                .withEnv("CP_PROVISIONER_PASSWORD", PASSWORDS.get("cp_provisioner"))
                .withEnv("DP_APP_PASSWORD", PASSWORDS.get("dp_app"));
        container.start();
        return container;
    }

    /** JDBC URL of database {@code ctms}. */
    public static String jdbcUrl() {
        return jdbcUrl(DATABASE);
    }

    private static String jdbcUrl(String database) {
        return "jdbc:postgresql://" + CONTAINER.getHost() + ":" + CONTAINER.getMappedPort(5432) + "/" + database;
    }

    public static String password(String role) {
        String password = PASSWORDS.get(role);
        if (password == null) {
            throw new IllegalArgumentException("Unknown role " + role);
        }
        return password;
    }

    /** Connects to {@code ctms} as one of the bootstrap roles. */
    public static Connection connectAs(String role) throws SQLException {
        return DriverManager.getConnection(jdbcUrl(), role, password(role));
    }

    /** Connects to {@code ctms} as the container superuser, for test fixtures only (pooled). */
    public static Connection connectAsSuperuser() throws SQLException {
        return SUPERUSER_POOL.getConnection();
    }

    private static HikariDataSource superuserPool() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(jdbcUrl());
        config.setUsername(CONTAINER.getUsername());
        config.setPassword(CONTAINER.getPassword());
        config.setMaximumPoolSize(4);
        config.setMinimumIdle(1);
        config.setPoolName("test-superuser");
        return new HikariDataSource(config);
    }

    /**
     * Empties every control table created by Liquibase, as the superuser ({@code cp_app} may not delete history or
     * audit rows). Gives each test a fresh state (test spec section 2).
     */
    public static void truncateControlTables() throws SQLException {
        try (Connection c = connectAsSuperuser(); Statement s = c.createStatement()) {
            s.execute("TRUNCATE control.audit_events, control.tenant_status_history, control.jobs, "
                    + "control.idempotency_keys, control.tenants, control.migration_waves, "
                    + "control.tenant_identity CASCADE");
        }
    }

    /** Runs the bootstrap script again inside the container, as an operator would. */
    public static ExecResult rerunBootstrap() throws Exception {
        return CONTAINER.execInContainer("sh", "/docker-entrypoint-initdb.d/01-bootstrap.sh");
    }

    private static String randomPassword() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
