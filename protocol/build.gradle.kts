plugins {
    `java-library`
    kotlin("jvm") version "2.1.21"
    kotlin("plugin.serialization") version "2.1.21"
}

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
}

kotlin {
    jvmToolchain(17)
    sourceSets.named("main") {
        kotlin.srcDir(layout.projectDirectory.dir("generated/kotlin"))
    }
}

val generateProtocol by tasks.registering(Exec::class) {
    workingDir(rootProject.projectDir)
    commandLine("node", "tools/generate-kotlin.mjs", "--check-gaps")
    inputs.files(rootProject.files(
        "tools/generate-kotlin.mjs", "tools/export-descriptors.mjs", "tools/contract-gaps.mjs",
        "protocol.json", "contract-gaps.json",
    ))
    outputs.dir(layout.projectDirectory.dir("generated"))
}

tasks.named("compileKotlin") {
    dependsOn(generateProtocol)
}
