plugins {
    id("com.android.library")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("io.gitlab.arturbosch.detekt")
}

// docs/14 §3.3: the spacing gate. The rule set lives in :tools:detekt-rules and reads only the
// syntax tree, so it can tell `AoyuonDimens.Spacing.md` from `16.dp` without a regular expression.
detekt {
    buildUponDefaultConfig = false
    config.setFrom(rootProject.files("config/detekt/detekt.yml"))
    source.setFrom(files("src/main/java", "src/main/kotlin", "src/test/java", "src/debug/java"))
}

// The vendored tree has to be kept away from detekt's *parser*, not just from the rule: detekt
// 1.23.8 carries a Kotlin compiler older than the one `LayerRecorder.kt` needs (context
// parameters), and a parse failure would fail the task before any rule could decide anything.
tasks.withType<io.gitlab.arturbosch.detekt.Detekt>().configureEach {
    exclude("**/com/kyant/**")
}

android {
    namespace = "io.aoyuon.dsh.designsystem"
    compileSdk = 36
    defaultConfig { minSdk = 24 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
}

// com/kyant/backdrop (vendored, see third-party/android-liquid-glass/VENDOR.md) declares
// `context(node: DelegatableNode)` in LayerRecorder.kt, which is a context parameter. Upstream
// builds it with this flag on Kotlin 2.3.10, and so does this module.
kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xcontext-parameters")
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.05.00"))
    implementation("androidx.compose.runtime:runtime")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.annotation:annotation:1.9.1")
    // The vendored effects/Lens.kt uses com.kyant.shapes.RoundedRectangularShape; this is the only
    // artifact of the upstream author that is not vendored. It is on Maven Central (1.2.0 is the
    // version upstream pins in its own catalog).
    implementation("io.github.kyant0:shapes:1.2.0")
    // @Preview annotations for the 24 component shots (docs/14 §2).
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    detektPlugins(project(":tools:detekt-rules"))
}
