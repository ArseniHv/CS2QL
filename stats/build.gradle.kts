// Statistics for result cards: Wilson intervals, the cluster bootstrap, tests against a baseline and
// Benjamini-Hochberg. Plain Java with no dependencies, so every formula is visible and tested here.
dependencies {
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.jqwik)
    testRuntimeOnly(libs.junit.launcher)
}
