rootProject.name = "cs2ql"

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

// Modules are added when needed.
include("db")
include("ingest")
include("core")
include("stats")
include("engine")
include("cli")
include("api")
