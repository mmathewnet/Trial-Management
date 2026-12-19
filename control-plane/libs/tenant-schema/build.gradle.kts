// The Liquibase "tenant" track (constitution 6.3, plan 002 D3/D4): the changelog applied to every tenant schema.
// Owned by the data-plane team for its content; versioned with one file per tenant version.
plugins {
    `java-library`
}

dependencies {
    api(platform(libs.spring.boot.bom))

    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.snakeyaml)
    testRuntimeOnly(libs.junit.platform.launcher)
}
