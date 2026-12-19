package com.cip.controlplane;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Control-plane API: tenant registry, lifecycle, provisioning and platform administration.
 * One modular service (ADR-008); each module lives in its own package under this one.
 */
@SpringBootApplication
public class ControlPlaneApplication {

    static {
        // Liquibase 5 can send product-usage analytics to its vendor; nothing leaves our systems (constitution 4).
        // Set before any Liquibase run, including the control track at start-up; an explicit setting wins.
        if (System.getProperty("liquibase.analytics.enabled") == null) {
            System.setProperty("liquibase.analytics.enabled", "false");
        }
    }

    public static void main(String[] args) {
        SpringApplication.run(ControlPlaneApplication.class, args);
    }
}
