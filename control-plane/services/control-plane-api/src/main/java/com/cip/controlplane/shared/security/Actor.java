package com.cip.controlplane.shared.security;

/**
 * Who performed an action, for audit events (spec 009 FR-009-1).
 *
 * @param id    {@code user:<keycloak user id>}, {@code client:<client id>} or {@code system}
 * @param realm the Keycloak realm of the token, or {@code internal} for {@link #SYSTEM}
 * @param ip    the caller's IP address, or {@code null} outside a request
 */
public record Actor(String id, String realm, String ip) {

    /** Work done by the service itself, without a caller (for example background jobs). */
    public static final Actor SYSTEM = new Actor("system", "internal", null);
}
