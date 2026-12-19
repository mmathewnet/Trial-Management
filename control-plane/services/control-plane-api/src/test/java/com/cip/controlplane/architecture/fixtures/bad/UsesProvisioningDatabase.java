package com.cip.controlplane.architecture.fixtures.bad;

import com.cip.controlplane.provisioning.infrastructure.ProvisioningDatabase;

/** Fixture for TS-002-50: a class outside provisioning.infrastructure holding the DDL connection. */
public class UsesProvisioningDatabase {

    private final ProvisioningDatabase database;

    public UsesProvisioningDatabase(ProvisioningDatabase database) {
        this.database = database;
    }

    public ProvisioningDatabase database() {
        return database;
    }
}
