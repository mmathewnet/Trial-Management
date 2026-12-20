package com.cip.controlplane.support;

import org.testcontainers.containers.Network;

/** One Docker network for the test containers that talk to each other (Keycloak sends email to Mailpit). */
public final class TestNetwork {

    public static final Network NETWORK = Network.newNetwork();

    private TestNetwork() {
    }
}
