rootProject.name = "cs2ql"

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

// Modules are added when a milestone needs them (see PLAN.md and the planned layout in docs).
include("db")
include("ingest")
include("core")
include("stats")
include("engine")
include("cli")
include("api")
