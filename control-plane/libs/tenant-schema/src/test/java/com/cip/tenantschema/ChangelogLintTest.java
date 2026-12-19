package com.cip.tenantschema;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Online-migration rules for the tenant track (plan 002 D9).
 *
 * <p>Spec 002, task T02: TS-002-23.
 */
class ChangelogLintTest {

    @Test
    @DisplayName("TS-002-23 the real tenant changelog passes the online-migration rules")
    void realChangelogPasses() {
        assertThat(ChangelogLint.lintMaster(TenantChangelog.DEFAULT_MASTER)).isEmpty();
    }

    @ParameterizedTest(name = "TS-002-23 {0} is refused")
    @CsvSource({
            "modify-data-type.yaml,      modifyDataType",
            "alter-type.yaml,            ALTER COLUMN ... TYPE",
            "not-null-no-default.yaml,   NOT NULL without a default",
            "add-not-null.yaml,          addNotNullConstraint",
            "set-not-null.yaml,          SET NOT NULL",
            "index-not-concurrent.yaml,  must be CONCURRENTLY",
            "concurrent-in-tx.yaml,      runInTransaction: false",
            "index-existing-table.yaml,  index on existing table"})
    @DisplayName("TS-002-23 changesets that would lock or rewrite a table are refused")
    void forbiddenPatternsRefused(String sample, String expected) {
        List<String> violations = ChangelogLint.lintChanges("lint-samples/" + sample);

        assertThat(violations).anyMatch(v -> v.contains(expected));
    }

    @Test
    @DisplayName("TS-002-23 allowed patterns pass: nullable column, column with default, concurrent index, new table")
    void allowedPatternsPass() {
        assertThat(ChangelogLint.lintChanges("lint-samples/allowed.yaml")).isEmpty();
    }

    @Test
    @DisplayName("TS-002-23 a version file must end with its tag")
    void versionFileNeedsTag() {
        assertThat(ChangelogLint.lintVersionFile("lint-samples/allowed.yaml", 2)).anyMatch(v -> v.contains("tagDatabase v2"));
    }
}
