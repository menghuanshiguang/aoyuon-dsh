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
