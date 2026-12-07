// The `cs2ql` command: runs a query against a dataset version and prints the result as text or Result JSON
// (docs/result-json.md). The runner and statistics live in engine; this module only parses arguments and prints.
plugins {
    application
}

dependencies {
    implementation(project(":engine"))

    testImplementation(libs.jackson.databind)
    runtimeOnly(libs.postgresql)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.jqwik)
    testRuntimeOnly(libs.junit.launcher)
    testImplementation(platform(libs.testcontainers.bom))
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(project(":ingest"))  // loads synthetic and prototype datasets for the differential tests
    testImplementation(testFixtures(project(":ingest")))  // SyntheticData
    testRuntimeOnly(libs.postgresql)
}

application {
    mainClass = "io.github.arsenihv.cs2ql.cli.Main"
    applicationName = "cs2ql"
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
    standardInput = System.`in`
}

// Differential tests read docs/examples.md; the prototype reference test also needs the gitignored CSV.
tasks.test {
    systemProperty("cs2ql.root", rootDir.absolutePath)
    inputs.files(rootProject.file("docs/examples.md"), rootProject.file("data/map_picks_last6m_top50.csv"))
        .withPropertyName("exampleInputs")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}

// Benchmarks against the local database (docs/verification.md): ./gradlew :cli:bench --args="--explain build/plans"
tasks.register<JavaExec>("bench") {
    group = "verification"
    description = "Times compilation and queries on a loaded dataset and optionally writes EXPLAIN ANALYZE plans."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "io.github.arsenihv.cs2ql.cli.Bench"
    workingDir = rootDir
}

// Load test against a running API with its rate limits raised (docs/verification.md, "Load test"):
// ./gradlew :cli:loadtest --args="--url http://localhost:18080 --users 1,4,8,16,32 --seconds 20"
tasks.register<JavaExec>("loadtest") {
    group = "verification"
    description = "Sends queries from many virtual users at once and reports throughput, latency and status codes."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "io.github.arsenihv.cs2ql.cli.LoadTest"
    workingDir = rootDir
}
