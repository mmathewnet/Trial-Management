plugins {
    java
    alias(libs.plugins.spring.boot)
}

dependencies {
    implementation(platform(libs.spring.boot.bom))
    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.boot.starter.actuator)
    implementation(libs.spring.boot.starter.jdbc)
    implementation(libs.spring.boot.starter.liquibase)
    implementation(libs.spring.boot.starter.validation)
    implementation(libs.spring.boot.starter.security.oauth2.resource.server)
    runtimeOnly(libs.postgresql)

    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.archunit.junit5)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(project(":libs:tenant-directory-client"))
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    // The test database is bootstrapped by the same script as production (ADR-013, task T02).
    val bootstrapDir = rootProject.layout.projectDirectory.dir("local/db")
    inputs.dir(bootstrapDir).withPropertyName("bootstrapDir")
    systemProperty("ctms.bootstrapDir", bootstrapDir.asFile.absolutePath)
}

tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
    // Run from control-plane/ so the optional .env file there is found (application.yml).
    workingDir = rootProject.projectDir
}
