// Java client library the data plane uses to read the control-plane tenant directory
// (ADR-010). Implemented in spec 001, task T14.
plugins {
    `java-library`
}

dependencies {
    api(platform(libs.spring.boot.bom))
}
