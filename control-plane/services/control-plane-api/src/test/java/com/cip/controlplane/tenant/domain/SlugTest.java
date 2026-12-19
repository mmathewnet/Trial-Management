package com.cip.controlplane.tenant.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class SlugTest {

    private static final String LONGEST = "abbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"; // 31 characters
    private static final String IDENTIFIER_RULE = "^[a-z][a-z0-9_]{2,40}$"; // constitution 1.4

    @ParameterizedTest
    @ValueSource(strings = {"abc", "acme-labs", "a1-b2", "acme2026", "admin-team", LONGEST})
    @DisplayName("TS-001-10 valid slugs are accepted")
    void validSlugsAreAccepted(String value) {
        assertThat(Slug.of(value).value()).isEqualTo(value);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
        "ab",                    // too short
        "abbbbbbbbbbbbbbbbbbbbbbbbbbbbbbc", // 32 characters
        "Acme",                  // uppercase
        "ACME",
        "1abc",                  // leading digit
        "-abc",                  // leading hyphen
        "abc-",                  // trailing hyphen
        "a--b",                  // double hyphen
        "acme_labs",             // underscore not allowed (subdomain)
        "ac me",                 // space
        " acme",
        "äbc",                   // non-ASCII
        "acme.labs",
        "acme;drop"
    })
    @DisplayName("TS-001-11 invalid slugs are refused as INVALID_FORMAT")
    void invalidSlugsAreRefused(String value) {
        assertThatThrownBy(() -> Slug.of(value))
            .isInstanceOfSatisfying(InvalidSlugException.class,
                e -> assertThat(e.reason()).isEqualTo(InvalidSlugException.Reason.INVALID_FORMAT));
    }

    @Test
    @DisplayName("TS-001-12 derived names follow ADR-009")
    void derivedNames() {
        Slug slug = Slug.of("acme-labs");

        assertThat(slug.schemaName()).isEqualTo("tenant_acme_labs");
        assertThat(slug.dbRole()).isEqualTo("tenant_acme_labs_rw");
        assertThat(slug.realmName()).isEqualTo("t-acme-labs");
        assertThat(slug.subdomain()).isEqualTo("acme-labs");
    }

    @Test
    @DisplayName("TS-001-12 longest slug gives a 38-character schema and 41-character role, both valid identifiers")
    void longestSlugFitsIdentifierRule() {
        Slug slug = Slug.of(LONGEST);

        assertThat(slug.schemaName()).hasSize(38).matches(IDENTIFIER_RULE);
        assertThat(slug.dbRole()).hasSize(41).matches(IDENTIFIER_RULE);
    }

    @Test
    @DisplayName("TS-001-12 different slugs never produce the same schema name")
    void schemaNamesAreUnique() {
        // Hyphens become underscores; slugs cannot contain underscores, so the mapping is one-to-one.
        assertThat(Slug.of("acme-labs").schemaName()).isNotEqualTo(Slug.of("acmelabs").schemaName());
    }

    @ParameterizedTest
    @ValueSource(strings = {"platform", "admin", "api", "www", "app", "control", "public", "keycloak"})
    @DisplayName("TS-001-14 each reserved slug is refused as RESERVED")
    void reservedSlugsAreRefused(String value) {
        assertThatThrownBy(() -> Slug.of(value))
            .isInstanceOfSatisfying(InvalidSlugException.class,
                e -> assertThat(e.reason()).isEqualTo(InvalidSlugException.Reason.RESERVED));
    }

    @Test
    @DisplayName("TS-001-14 reserved list is exactly the eight names of FR-001-2")
    void reservedListIsComplete() {
        assertThat(Slug.RESERVED)
            .containsExactlyInAnyOrder("platform", "admin", "api", "www", "app", "control", "public", "keycloak");
    }

    @Test
    @DisplayName("TS-001-14 a slug that only starts with a reserved word is allowed")
    void reservedPrefixIsAllowed() {
        assertThat(Slug.of("admin-team").value()).isEqualTo("admin-team");
    }

    @Test
    @DisplayName("TS-001-14 rejection messages do not echo the submitted value")
    void messageDoesNotEchoInput() {
        assertThatThrownBy(() -> Slug.of("Evil<script>"))
            .hasMessageNotContaining("Evil")
            .hasMessageNotContaining("<script>");
    }
}
