package com.cip.controlplane.support;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reads and writes test data as the database superuser, bypassing the application. */
public final class TestDb {

    private TestDb() {
    }

    public static long count(String table) {
        return ((Number) rows("SELECT count(*) AS n FROM " + table).get(0).get("n")).longValue();
    }

    /** Rows as column → value; {@code jsonb} values as their JSON text. */
    public static List<Map<String, Object>> rows(String sql) {
        try (Connection c = PostgresTestDatabase.connectAsSuperuser();
                Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(sql)) {
            List<Map<String, Object>> rows = new ArrayList<>();
            while (rs.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    Object value = rs.getObject(i);
                    boolean json = value != null && value.getClass().getSimpleName().equals("PGobject");
                    row.put(rs.getMetaData().getColumnName(i), json ? value.toString() : value);
                }
                rows.add(row);
            }
            return rows;
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Drops every provisioned tenant schema and tenant role (names {@code tenant_*}, {@code tenant_*_rw}). */
    public static void dropTenantSchemasAndRoles() {
        execute("""
                DO $$ DECLARE r record; BEGIN
                  FOR r IN SELECT nspname FROM pg_namespace WHERE nspname LIKE 'tenant\\_%' LOOP
                    EXECUTE format('DROP SCHEMA %I CASCADE', r.nspname);
                  END LOOP;
                  FOR r IN SELECT rolname FROM pg_roles WHERE rolname LIKE 'tenant\\_%\\_rw' LOOP
                    EXECUTE format('DROP OWNED BY %I', r.rolname);
                    EXECUTE format('DROP ROLE %I', r.rolname);
                  END LOOP;
                END $$""");
    }

    /** One value from the first row. */
    public static Object value(String sql) {
        List<Map<String, Object>> rows = rows(sql);
        return rows.isEmpty() ? null : rows.get(0).values().iterator().next();
    }

    public static void execute(String sql) {
        try (Connection c = PostgresTestDatabase.connectAsSuperuser(); Statement s = c.createStatement()) {
            s.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
