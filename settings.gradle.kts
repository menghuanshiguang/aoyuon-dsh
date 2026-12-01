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
// docs/17: the phone side of docs/04. A plain JVM module so the frame handling is testable without an
// emulator, and so nothing here can quietly reach for an Android API.
include(":engine-remote")
// The spacing gate itself: a detekt RuleSetProvider, checked in like any other source.
include(":tools:detekt-rules")
