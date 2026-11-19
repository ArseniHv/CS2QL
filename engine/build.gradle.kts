// Runs a compiled query against a dataset version in PostgreSQL and computes its statistics: the JDBC runner, the
// statistics layer, the Result JSON (docs/result-json.md) and the text report. Shared by cli and api, so both emit
// the same Result JSON.
dependencies {
    api(project(":core"))
    api(project(":db"))  // DatasetVersions: the version list and the default
    implementation(project(":stats"))
    implementation(libs.jackson.databind)
    runtimeOnly(libs.postgresql)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.jqwik)
    testRuntimeOnly(libs.junit.launcher)
    testImplementation(platform(libs.testcontainers.bom))
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(project(":ingest"))  // the property tests load generated datasets through the real loader
    testRuntimeOnly(libs.postgresql)
}
