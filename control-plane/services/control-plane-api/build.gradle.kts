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
    implementation(libs.spring.boot.starter.opentelemetry)
    implementation(libs.springdoc.webmvc.api)
    implementation(project(":libs:tenant-schema"))
    runtimeOnly(libs.postgresql)

    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.archunit.junit5)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(project(":libs:tenant-directory-client"))
    testImplementation(libs.opentelemetry.sdk.testing)
    testRuntimeOnly(libs.junit.platform.launcher)
}

// TS-001-38 (spec 008 AC-008-2): no admin email in clear text and no token in the logs of the whole test run.
val scanTestLogs = tasks.register("scanTestLogs") {
    val results = layout.buildDirectory.dir("test-results/test")
    inputs.dir(results).optional().withPropertyName("testResults")
    doLast {
        val email = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)*\.(example|test)\b""")
        val jwt = Regex("""eyJ[A-Za-z0-9_-]{10,}\.eyJ[A-Za-z0-9_-]{10,}""")
        // TS-002-42: tenant schema and role names (tenant_<slug>, tenant_<slug>_rw), but not column or table names.
        val tenantName = Regex("""\btenant_[a-z0-9_]+""")
        val allowedNames = setOf("tenant_id", "tenant_schema_info", "tenant_schema_versions", "tenant_status_history")
        // TS-003-36: every secret the tests make starts with "tsecret" (KeycloakTestServer.SECRET_MARKER).
        val secret = Regex("""tsecret[0-9a-f]{8,}""")
        val logs = Regex("""<system-(out|err)><!\[CDATA\[(.*?)]]></system-\1>""", RegexOption.DOT_MATCHES_ALL)
        val findings = mutableListOf<String>()
        results.get().asFile.listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
            logs.findAll(file.readText()).forEach { block ->
                val text = block.groupValues[2]
                email.findAll(text).forEach { findings += "${file.name}: email ${it.value}" }
                jwt.findAll(text).forEach { findings += "${file.name}: token ${it.value.take(12)}..." }
                tenantName.findAll(text).filter { it.value !in allowedNames }
                    .forEach { findings += "${file.name}: tenant schema or role name ${it.value}" }
                if (secret.containsMatchIn(text)) {
                    findings += "${file.name}: a test secret (Keycloak, cp-identity, SMTP or user password)"
                }
            }
        }
        if (findings.isNotEmpty()) {
            throw GradleException("TS-001-38 / TS-002-42 / TS-003-36 personal data, tokens, schema names or secrets in test logs:\n" + findings.distinct().take(20).joinToString("\n"))
        }
        logger.lifecycle("TS-001-38 / TS-002-42 / TS-003-36 log scan: no email address, token, tenant schema name or secret in test logs")
    }
}

tasks.named("check") { dependsOn(scanTestLogs) }

// Settings every test task needs.
tasks.withType<Test>().configureEach {
    // The test database is bootstrapped by the same script as production (ADR-013, task T02).
    val bootstrapDir = rootProject.layout.projectDirectory.dir("local/db")
    inputs.dir(bootstrapDir).withPropertyName("bootstrapDir")
    systemProperty("ctms.bootstrapDir", bootstrapDir.asFile.absolutePath)
    // Keep few Spring test contexts alive at once: each holds a web server and a connection pool.
    systemProperty("spring.test.context.cache.maxSize", "3")
}

tasks.test {
    useJUnitPlatform {
        // Timing tests run on their own (task performanceTest, TS-001-60).
        excludeTags("performance")
    }
    // TS-001-62: the committed OpenAPI document; -PopenapiUpdate rewrites it from the code.
    systemProperty("ctms.openapiFile", layout.projectDirectory.file("openapi.yaml").asFile.absolutePath)
    systemProperty("ctms.openapiUpdate", project.hasProperty("openapiUpdate").toString())
    if (project.hasProperty("openapiUpdate")) {
        outputs.upToDateWhen { false }
    }
    finalizedBy(scanTestLogs)
}

// TS-001-60 (AC-001-1 latency). Not part of build or check: ./gradlew performanceTest
tasks.register<Test>("performanceTest") {
    description = "Runs the latency tests tagged 'performance'."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform { includeTags("performance") }
    outputs.upToDateWhen { false }
}


tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
    // Run from control-plane/ so the optional .env file there is found (application.yml).
    workingDir = rootProject.projectDir
}
