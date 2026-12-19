package com.cip.controlplane.architecture.fixtures.bad.domain;

import org.springframework.util.Assert;

/** Bad on purpose: a domain class that depends on Spring. Used only to prove TS-001-50 catches it. */
public final class DomainClassUsingSpring {

    public void check(Object value) {
        Assert.notNull(value, "value");
    }
}
