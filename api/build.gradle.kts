// The HTTP API: a thin Spring Boot layer over engine. No query logic lives here (docs/api.md). The production jar
// also serves the built web app from classpath:/static (see the Dockerfile).
import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    alias(libs.plugins.spring.boot)
}

dependencies {
    implementation(platform(SpringBootPlugin.BOM_COORDINATES))
    implementation(project(":engine"))
    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.boot.starter.jdbc)
    implementation(libs.jackson.databind)
    runtimeOnly(libs.postgresql)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
    testImplementation(platform(libs.testcontainers.bom))
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(project(":ingest"))  // loads a small dataset through the real loader
    testImplementation(testFixtures(project(":ingest")))  // SyntheticData
}

springBoot {
    mainClass = "io.github.arsenihv.cs2ql.api.ApiApplication"
}

// The Docker build passes the built web app: ./gradlew :api:bootJar -PwebDist=web/dist. Without it the jar is the API
// alone, and the web app runs from Vite in development.
val webDist = providers.gradleProperty("webDist")
tasks.named<ProcessResources>("processResources") {
    if (webDist.isPresent) {
        from(rootProject.file(webDist.get())) { into("static") }
    }
}

tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
    workingDir = rootDir
}
