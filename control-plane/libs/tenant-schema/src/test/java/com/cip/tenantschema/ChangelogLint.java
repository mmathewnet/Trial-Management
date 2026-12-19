package com.cip.tenantschema;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.yaml.snakeyaml.Yaml;

/**
 * Build-time check of tenant changesets against the online-migration rules of plan 002 D9: a migration must never
 * hold long locks or rewrite an existing table. Expand/contract instead.
 */
final class ChangelogLint {

    private static final Pattern ALTER_TYPE = Pattern.compile("alter\\s+column\\s+\\S+\\s+(set\\s+data\\s+)?type\\b");
    private static final Pattern SET_NOT_NULL = Pattern.compile("set\\s+not\\s+null");
    private static final Pattern CREATE_INDEX = Pattern.compile("create\\s+(unique\\s+)?index\\b");
    private static final Pattern CONCURRENTLY = Pattern.compile("create\\s+(unique\\s+)?index\\s+concurrently\\b");
    private static final Pattern VERSION_FILE = Pattern.compile("v(\\d{4})\\.yaml");

    private ChangelogLint() {
    }

    /** Violations in the master changelog and every version file it includes; empty if all is well. */
    static List<String> lintMaster(String masterPath) {
        List<String> violations = new ArrayList<>();
        String dir = masterPath.substring(0, masterPath.lastIndexOf('/') + 1);
        for (Map<String, Object> entry : entries(load(masterPath))) {
            if (entry.get("include") instanceof Map<?, ?> include) {
                String file = String.valueOf(include.get("file"));
                var m = VERSION_FILE.matcher(file);
                if (!m.matches()) {
                    violations.add(file + ": tenant changelog files must be named vNNNN.yaml");
                    continue;
                }
                violations.addAll(lintVersionFile(dir + file, Integer.parseInt(m.group(1))));
            } else {
                violations.add(masterPath + ": the master changelog may only include version files");
            }
        }
        return violations;
    }

    /** Rules for one version file: allowed changes only, and the last changeset tags the version. */
    static List<String> lintVersionFile(String path, int version) {
        List<String> violations = lintChanges(path);
        List<Map<String, Object>> changeSets = changeSets(load(path));
        boolean tagged = !changeSets.isEmpty() && changes(changeSets.get(changeSets.size() - 1)).stream()
                .anyMatch(c -> c.get("tagDatabase") instanceof Map<?, ?> tag && ("v" + version).equals(tag.get("tag")));
        if (!tagged) {
            violations.add(path + ": the last changeset must be tagDatabase v" + version);
        }
        return violations;
    }

    /** Rules on the changes of every changeset in one file. */
    static List<String> lintChanges(String path) {
        List<String> violations = new ArrayList<>();
        for (Map<String, Object> changeSet : changeSets(load(path))) {
            String id = path + " changeset " + changeSet.get("id");
            boolean inTransaction = !Boolean.FALSE.equals(changeSet.get("runInTransaction"));
            Set<String> createdTables = new HashSet<>();
            for (Map<String, Object> change : changes(changeSet)) {
                if (change.get("createTable") instanceof Map<?, ?> create) {
                    createdTables.add(String.valueOf(create.get("tableName")));
                }
            }
            for (Map<String, Object> change : changes(changeSet)) {
                String type = change.keySet().iterator().next();
                Object body = change.get(type);
                switch (type) {
                    case "modifyDataType" -> violations.add(id + ": modifyDataType rewrites the table; add a new column instead");
                    case "addNotNullConstraint" -> violations.add(id + ": addNotNullConstraint scans and locks the table");
                    case "addColumn" -> violations.addAll(checkAddColumn(id, (Map<?, ?>) body));
                    case "createIndex" -> {
                        String table = String.valueOf(((Map<?, ?>) body).get("tableName"));
                        if (!createdTables.contains(table)) {
                            violations.add(id + ": index on existing table " + table
                                    + " must be CREATE INDEX CONCURRENTLY in a changeset with runInTransaction: false");
                        }
                    }
                    case "sql" -> violations.addAll(checkSql(id, body, inTransaction));
                    default -> { }
                }
            }
        }
        return violations;
    }

    private static List<String> checkAddColumn(String id, Map<?, ?> addColumn) {
        List<String> violations = new ArrayList<>();
        for (Object item : (List<?>) addColumn.get("columns")) {
            Map<?, ?> column = (Map<?, ?>) ((Map<?, ?>) item).get("column");
            boolean notNull = column.get("constraints") instanceof Map<?, ?> c && Boolean.FALSE.equals(c.get("nullable"));
            boolean hasDefault = column.keySet().stream().anyMatch(k -> String.valueOf(k).startsWith("defaultValue"));
            if (notNull && !hasDefault) {
                violations.add(id + ": new column " + column.get("name") + " is NOT NULL without a default");
            }
        }
        return violations;
    }

    private static List<String> checkSql(String id, Object body, boolean inTransaction) {
        String sql = (body instanceof Map<?, ?> m ? String.valueOf(m.get("sql")) : String.valueOf(body))
                .toLowerCase(Locale.ROOT);
        List<String> violations = new ArrayList<>();
        if (ALTER_TYPE.matcher(sql).find()) {
            violations.add(id + ": ALTER COLUMN ... TYPE rewrites the table; add a new column instead");
        }
        if (SET_NOT_NULL.matcher(sql).find()) {
            violations.add(id + ": SET NOT NULL scans and locks the table");
        }
        boolean creates = CREATE_INDEX.matcher(sql).find();
        boolean concurrently = CONCURRENTLY.matcher(sql).find();
        if (creates && !concurrently) {
            violations.add(id + ": CREATE INDEX must be CONCURRENTLY");
        }
        if (concurrently && inTransaction) {
            violations.add(id + ": CREATE INDEX CONCURRENTLY needs runInTransaction: false");
        }
        return violations;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> entries(Map<String, Object> changelog) {
        Object list = changelog.get("databaseChangeLog");
        return list == null ? List.of() : (List<Map<String, Object>>) list;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> changeSets(Map<String, Object> changelog) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> entry : entries(changelog)) {
            if (entry.get("changeSet") instanceof Map<?, ?> cs) {
                result.add((Map<String, Object>) cs);
            }
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> changes(Map<String, Object> changeSet) {
        Object list = changeSet.get("changes");
        return list == null ? List.of() : (List<Map<String, Object>>) list;
    }

    private static Map<String, Object> load(String path) {
        try (InputStream in = ChangelogLint.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalArgumentException("Not on the class path: " + path);
            }
            return new Yaml().load(in);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
