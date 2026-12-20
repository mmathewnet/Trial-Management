package com.cip.controlplane.tenant.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;

import com.cip.controlplane.shared.security.SecurityProperties;
import com.cip.controlplane.shared.security.TenantRealmTrust;
import com.cip.controlplane.tenant.domain.InvalidSlugException;
import com.cip.controlplane.tenant.domain.Slug;
import com.cip.controlplane.tenant.domain.TenantRepository;

/**
 * Tenant realms the control plane trusts (spec 003 FR-003-4, plan D7): realm {@code t-<slug>} of a tenant that is
 * {@code ACTIVE} or {@code SUSPENDED} (a suspended tenant is read-only, its users still sign in). Answers are cached
 * for {@code cp.security.tenant-realm-cache} (default 60 s).
 */
@Service
public class TenantRealmTrustService implements TenantRealmTrust {

    private static final Set<String> TRUSTED = Set.of("ACTIVE", "SUSPENDED");

    private record Answer(boolean trusted, Instant until) {
    }

    private final TenantRepository tenants;
    private final SecurityProperties properties;
    private final Clock clock;
    private final Map<String, Answer> cache = new ConcurrentHashMap<>();

    public TenantRealmTrustService(TenantRepository tenants, SecurityProperties properties, Clock clock) {
        this.tenants = tenants;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public boolean isTrusted(String realm) {
        Instant now = clock.instant();
        Answer cached = cache.get(realm);
        if (cached != null && now.isBefore(cached.until())) {
            return cached.trusted();
        }
        boolean trusted = lookup(realm);
        cache.put(realm, new Answer(trusted, now.plus(properties.tenantRealmCache())));
        return trusted;
    }

    private boolean lookup(String realm) {
        if (realm == null || !realm.startsWith("t-")) {
            return false;
        }
        try {
            return tenants.findBySlug(Slug.of(realm.substring(2)))
                    .map(t -> TRUSTED.contains(t.status().name()))
                    .orElse(false);
        } catch (InvalidSlugException e) {
            return false;
        }
    }
}
