// Java client library the data plane uses to read the control-plane tenant directory (ADR-010, spec 001 T14).
// Plain Java: no Spring and no JDBC, so a data-plane service can never reach the control schema through it.
plugins {
    `java-library`
}

dependencies {
    api(platform(libs.spring.boot.bom))
    implementation(libs.jackson.databind)
    implementation(libs.slf4j.api)
    // Tenant token signatures (TenantTokenVerifier, spec 003 plan D8). Plain Java, no Spring.
    implementation(libs.nimbus.jose.jwt)
    // Provided by the data-plane service's servlet container.
    compileOnly(libs.jakarta.servlet.api)

    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.jakarta.servlet.api)
    // Servlet mocks (MockHttpServletRequest) need spring-web; tests only, the library itself has no Spring.
    testImplementation(libs.spring.web)
    testImplementation(libs.archunit.junit5)
    testRuntimeOnly(libs.junit.platform.launcher)
}
