package com.cip.controlplane;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Control-plane API: tenant registry, lifecycle, provisioning and platform administration.
 * One modular service (ADR-008); each module lives in its own package under this one.
 */
@SpringBootApplication
public class ControlPlaneApplication {

    public static void main(String[] args) {
        SpringApplication.run(ControlPlaneApplication.class, args);
    }
}
