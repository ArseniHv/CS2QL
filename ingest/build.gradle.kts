// Source adapters, entity resolution and loading into a dataset-version schema.
plugins {
    application
    `java-test-fixtures`
}

dependencies {
    implementation(project(":db"))
    implementation(libs.jackson.databind)
    runtimeOnly(libs.postgresql)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
    testImplementation(platform(libs.testcontainers.bom))
    testImplementation(libs.testcontainers.postgresql)
    testRuntimeOnly(libs.postgresql)
}

application {
    mainClass = "io.github.arsenihv.cs2ql.ingest.IngestMain"
}

// Run from the repository root so data/ paths resolve the same as for the research scripts.
tasks.named<JavaExec>("run") {
    workingDir = rootDir
}

// The reference test reads docs/examples.md and the prototype CSV from the repository root. The CSV is gitignored
// (bo3.gg data, research only), so the test is skipped where it's missing, such as in CI.
tasks.test {
    systemProperty("cs2ql.root", rootDir.absolutePath)
    inputs.files(rootProject.file("docs/examples.md"), rootProject.file("data/map_picks_last6m_top50.csv"))
        .withPropertyName("referenceInputs")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
