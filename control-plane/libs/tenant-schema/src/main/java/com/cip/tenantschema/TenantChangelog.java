package com.cip.tenantschema;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The tenant changelog and its versions (plan 002 D4). A version is an integer N: file {@code vNNNN.yaml}, ending
 * with the Liquibase tag {@code vN}. Migrating a schema to version N means Liquibase {@code update-to-tag vN}.
 */
public final class TenantChangelog {

    /** The production tenant changelog, on the class path. */
    public static final String DEFAULT_MASTER = "db/changelog/tenant/db.changelog-tenant.yaml";

    private static final Pattern VERSION_FILE = Pattern.compile("file:\\s*(?:\\S*/)?v(\\d{4})\\.yaml");

    private final String masterPath;
    private final int latestVersion;

    public TenantChangelog(String masterPath) {
        this.masterPath = Objects.requireNonNull(masterPath, "masterPath");
        this.latestVersion = readLatestVersion(masterPath);
    }

    public static TenantChangelog defaultChangelog() {
        return new TenantChangelog(DEFAULT_MASTER);
    }

    public String masterPath() {
        return masterPath;
    }

    /** The highest version the changelog contains. */
    public int latestVersion() {
        return latestVersion;
    }

    public boolean contains(int version) {
        return version >= 1 && version <= latestVersion;
    }

    /** The Liquibase tag that ends version N. */
    public static String tag(int version) {
        if (version < 1) {
            throw new IllegalArgumentException("Tenant versions start at 1");
        }
        return "v" + version;
    }

    private static int readLatestVersion(String masterPath) {
        ClassLoader loader = TenantChangelog.class.getClassLoader();
        try (InputStream in = loader.getResourceAsStream(masterPath)) {
            if (in == null) {
                throw new IllegalStateException("Tenant changelog not found on the class path: " + masterPath);
            }
            Matcher m = VERSION_FILE.matcher(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            int expected = 1;
            while (m.find()) {
                int version = Integer.parseInt(m.group(1));
                if (version != expected) {
                    throw new IllegalStateException("Tenant versions must be included in order without gaps; found v"
                            + version + " where v" + expected + " was expected");
                }
                expected++;
            }
            if (expected == 1) {
                throw new IllegalStateException("Tenant changelog includes no version file");
            }
            return expected - 1;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read the tenant changelog " + masterPath, e);
        }
    }
}
