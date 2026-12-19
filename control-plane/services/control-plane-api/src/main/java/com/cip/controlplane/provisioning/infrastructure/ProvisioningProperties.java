package com.cip.controlplane.provisioning.infrastructure;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Provisioning database access (plan 002 D5, D9).
 *
 * @param url              JDBC URL of database {@code ctms}
 * @param username         the DDL role, {@code cp_provisioner}
 * @param password         from Vault (local: {@code .env})
 * @param lockTimeout      longest wait for a lock in a tenant migration; users are never blocked longer (D9)
 * @param statementTimeout longest single statement in a tenant migration
 * @param staleLockAfter   a Liquibase lock older than this in a tenant schema is left over from a crash and released
 * @param changelog        the tenant changelog on the class path
 */
@ConfigurationProperties("cp.provisioning")
public record ProvisioningProperties(
        String url,
        String username,
        String password,
        @DefaultValue("5s") Duration lockTimeout,
        @DefaultValue("15m") Duration statementTimeout,
        @DefaultValue("2m") Duration staleLockAfter,
        @DefaultValue("db/changelog/tenant/db.changelog-tenant.yaml") String changelog) {

    @Override
    public String toString() {
        return "ProvisioningProperties[url=" + url + ", username=" + username + "]";
    }
}
