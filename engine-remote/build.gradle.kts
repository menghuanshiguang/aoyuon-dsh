plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
}

kotlin { jvmToolchain(17) }

// The PC side of docs/04 is an MCP server; this module is the phone's client for it. It is a plain
// JVM module on purpose: nothing here may touch Android APIs, so the frame handling is testable on a
// desk and the transport can be swapped (stdio today, ws in M4-B) without dragging the UI along.
//
// docs/17 §二: the three R1 tools are fs.write, fs.read and shell.exec. They are named in this module
// and nowhere else, so a rename breaks one file instead of a screen.
dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    testLogging { events("passed", "failed", "skipped") }
}
