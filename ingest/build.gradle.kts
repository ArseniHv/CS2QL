// Source adapters, entity resolution and loading into a dataset-version schema.
plugins {
    application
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
