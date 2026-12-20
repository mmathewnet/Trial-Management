package com.cip.controlplane.identity.application;

import java.util.Optional;

/** What the identity module needs from Keycloak (plan 003 D2-D5). Implemented in identity.infrastructure. */
public interface RealmAdministration {

    int templateVersion();

    boolean realmExists(String realm);

    /** Brings the realm to the template; true if it had to be created. */
    boolean ensureRealm(TenantRealm tenant);

    Optional<String> findUserByEmail(String realm, String email);

    /** Creates an enabled user with verified email who must set a password at first sign-in. */
    String createUser(String realm, String email);

    void grantTenantAdmin(String realm, String userId);

    boolean userExists(String realm, String userId);

    /** Whether the user has set a password (the invite was used). */
    boolean hasPassword(String realm, String userId);

    /** Invite: email with a one-time link to set a password, valid 72 hours (FR-003-2). */
    void sendInvite(TenantRealm tenant, String userId);

    /** Password reset email (plan 003 D12). */
    void sendPasswordReset(TenantRealm tenant, String userId);
}
