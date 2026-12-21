package com.cip.controlplane.identity.application;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.cip.controlplane.audit.application.AuditEntry;
import com.cip.controlplane.audit.application.AuditRecorder;
import com.cip.controlplane.audit.application.AuditResult;
import com.cip.controlplane.shared.error.ResourceNotFoundException;
import com.cip.controlplane.tenant.application.DirectoryEntry;
import com.cip.controlplane.tenant.application.TenantDetails;
import com.cip.controlplane.tenant.application.TenantService;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * A tenant's identity (spec 003, plan D5): its realm brought to the template with the first admin, and the one-time
 * invite. Both idempotent, so provisioning and the repair job can run them again.
 */
@Service
public class TenantIdentityService {

    private static final Logger LOG = LoggerFactory.getLogger(TenantIdentityService.class);

    private final TenantService tenants;
    private final RealmAdministration keycloak;
    private final TenantIdentityRepository identities;
    private final AuditRecorder audit;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private final MeterRegistry meters;

    public TenantIdentityService(TenantService tenants, RealmAdministration keycloak, TenantIdentityRepository identities,
            AuditRecorder audit, Clock clock, PlatformTransactionManager transactionManager, MeterRegistry meters) {
        this.meters = meters;
        this.tenants = tenants;
        this.keycloak = keycloak;
        this.identities = identities;
        this.audit = audit;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** Realm, role, client and first admin; records {@code tenant_identity} (provisioning step 6). */
    public void ensureIdentity(UUID tenantId) {
        TenantRealm tenant = realmOf(tenantId);
        String email = tenants.get(tenantId).firstAdminEmail();
        boolean created = keycloak.ensureRealm(tenant);
        String userId = keycloak.findUserByEmail(tenant.realm(), email)
                .orElseGet(() -> keycloak.createUser(tenant.realm(), email));
        keycloak.grantTenantAdmin(tenant.realm(), userId);
        transaction.executeWithoutResult(status -> {
            identities.upsert(tenantId, keycloak.templateVersion(), UUID.fromString(userId), clock.instant());
            Map<String, Object> after = new LinkedHashMap<>();
            after.put("templateVersion", keycloak.templateVersion());
            audit.record(new AuditEntry(created ? "identity.realm.create" : "identity.realm.update",
                    "tenant/" + tenantId + "/realm", tenantId, null, after, AuditResult.SUCCESS));
        });
        LOG.info("Tenant {} realm {} at template version {}", tenantId, created ? "created" : "updated",
                keycloak.templateVersion());
    }

    /** Sends the invite unless already sent (provisioning step 8). */
    public void sendInviteOnce(UUID tenantId) {
        TenantIdentityRepository.TenantIdentity identity = identities.find(tenantId)
                .orElseThrow(() -> new IllegalStateException("Tenant identity not set up"));
        if (identity.inviteSentAt() != null) {
            return;
        }
        sendInvite(realmOf(tenantId), identity.firstAdminUserId().toString());
        transaction.executeWithoutResult(status -> {
            identities.markInviteSent(tenantId, clock.instant());
            audit.record(new AuditEntry("identity.invite.send", "tenant/" + tenantId + "/first-admin", tenantId, null,
                    null, AuditResult.SUCCESS));
        });
        LOG.info("Tenant {} first-admin invite sent", tenantId);
    }

    /**
     * Repair (plan 003 D6): sends the invite again only if the first admin has never set a password; returns whether
     * it was sent.
     */
    public boolean resendInviteIfUnused(UUID tenantId) {
        TenantIdentityRepository.TenantIdentity identity = identities.find(tenantId)
                .orElseThrow(() -> new IllegalStateException("Tenant identity not set up"));
        TenantRealm tenant = realmOf(tenantId);
        String userId = identity.firstAdminUserId().toString();
        if (keycloak.hasPassword(tenant.realm(), userId)) {
            return false;
        }
        sendInvite(tenant, userId);
        transaction.executeWithoutResult(status -> {
            identities.markInviteSent(tenantId, clock.instant());
            audit.record(new AuditEntry("identity.invite.send", "tenant/" + tenantId + "/first-admin", tenantId, null,
                    null, AuditResult.SUCCESS));
        });
        return true;
    }

    /** Identity status for operators (plan 003 D12): no realm name, email or Keycloak address. */
    public IdentityStatus status(UUID tenantId) {
        TenantRealm tenant = realmOf(tenantId);
        boolean present = keycloak.realmExists(tenant.realm());
        return identities.find(tenantId)
                .map(i -> new IdentityStatus(i.templateVersion(), present ? "PRESENT" : "MISSING", i.inviteSentAt(),
                        present && i.firstAdminUserId() != null && keycloak.hasPassword(tenant.realm(), i.firstAdminUserId().toString())))
                .orElse(new IdentityStatus(null, present ? "PRESENT" : "MISSING", null, false));
    }

    /** Sends a password-reset email to a user of the tenant's realm (plan 003 D12); unknown user → 404. */
    public void resetCredentials(UUID tenantId, UUID userId) {
        TenantRealm tenant = realmOf(tenantId);
        if (!keycloak.userExists(tenant.realm(), userId.toString())) {
            throw new ResourceNotFoundException();
        }
        keycloak.sendPasswordReset(tenant, userId.toString());
        transaction.executeWithoutResult(status -> audit.record(new AuditEntry("identity.reset-credentials",
                "tenant/" + tenantId + "/user/" + userId, tenantId, null, null, AuditResult.SUCCESS)));
        LOG.info("Tenant {}: password reset sent to a user", tenantId);
    }

    /** Sends the invite and counts it in {@code cp.identity.invites{result}} (alert on {@code failed}, plan 003 section 12). */
    private void sendInvite(TenantRealm tenant, String userId) {
        try {
            keycloak.sendInvite(tenant, userId);
            invites("sent");
        } catch (RuntimeException e) {
            invites("failed");
            throw e;
        }
    }

    private void invites(String result) {
        Counter.builder("cp.identity.invites").description("First-admin invites").tag("result", result).register(meters)
                .increment();
    }

    private TenantRealm realmOf(UUID tenantId) {
        DirectoryEntry entry = tenants.directoryEntry(tenantId);
        TenantDetails details = tenants.get(tenantId);
        return new TenantRealm(tenantId, entry.slug(), entry.realmName(), details.displayName());
    }
}
