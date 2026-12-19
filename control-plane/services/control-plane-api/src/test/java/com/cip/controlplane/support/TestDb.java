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

    public static void execute(String sql) {
        try (Connection c = PostgresTestDatabase.connectAsSuperuser(); Statement s = c.createStatement()) {
            s.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
