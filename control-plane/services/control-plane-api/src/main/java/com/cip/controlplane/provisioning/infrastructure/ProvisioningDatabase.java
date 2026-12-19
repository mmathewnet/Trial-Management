package com.cip.controlplane.provisioning.infrastructure;

import java.sql.Connection;
import java.sql.SQLException;

import javax.sql.DataSource;

import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Connections as {@code cp_provisioner}, the only role allowed to run DDL in tenant schemas (constitution 4.3, plan
 * 002 D5). Deliberately not a Spring {@code DataSource} bean, so nothing else can pick it up, and not pooled: every
 * use gets a fresh connection, so session settings such as {@code lock_timeout} never carry over.
 */
public class ProvisioningDatabase {

    private final DataSource dataSource;

    public ProvisioningDatabase(ProvisioningProperties properties) {
        DriverManagerDataSource ds = new DriverManagerDataSource(properties.url(), properties.username(), properties.password());
        ds.setDriverClassName("org.postgresql.Driver");
        this.dataSource = ds;
    }

    public Connection connect() throws SQLException {
        return dataSource.getConnection();
    }
}
