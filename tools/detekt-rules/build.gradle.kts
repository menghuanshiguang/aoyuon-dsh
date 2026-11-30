plugins {
    kotlin("jvm")
}

kotlin { jvmToolchain(17) }

// detekt-api only: the rules are consumed by the detekt plugin, never by the app.
dependencies {
    compileOnly("io.gitlab.arturbosch.detekt:detekt-api:1.23.8")
    testImplementation("io.gitlab.arturbosch.detekt:detekt-api:1.23.8")
    testImplementation("io.gitlab.arturbosch.detekt:detekt-test:1.23.8")
    testImplementation("junit:junit:4.13.2")
}
