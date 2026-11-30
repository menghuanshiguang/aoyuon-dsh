pluginManagement {
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "aoyuon-dsh"
include(":protocol", ":domain", ":designsystem", ":ui", ":engine-local")
// The spacing gate itself: a detekt RuleSetProvider, checked in like any other source.
include(":tools:detekt-rules")
