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
import com.cip.controlplane.tenant.application.DirectoryEntry;
import com.cip.controlplane.tenant.application.TenantDetails;
import com.cip.controlplane.tenant.application.TenantService;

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

    public TenantIdentityService(TenantService tenants, RealmAdministration keycloak, TenantIdentityRepository identities,
            AuditRecorder audit, Clock clock, PlatformTransactionManager transactionManager) {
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
        keycloak.sendInvite(realmOf(tenantId), identity.firstAdminUserId().toString());
        transaction.executeWithoutResult(status -> {
            identities.markInviteSent(tenantId, clock.instant());
            audit.record(new AuditEntry("identity.invite.send", "tenant/" + tenantId + "/first-admin", tenantId, null,
                    null, AuditResult.SUCCESS));
        });
        LOG.info("Tenant {} first-admin invite sent", tenantId);
    }

    private TenantRealm realmOf(UUID tenantId) {
        DirectoryEntry entry = tenants.directoryEntry(tenantId);
        TenantDetails details = tenants.get(tenantId);
        return new TenantRealm(tenantId, entry.slug(), entry.realmName(), details.displayName());
    }
}
