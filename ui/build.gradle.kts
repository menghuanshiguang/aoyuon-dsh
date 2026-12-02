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

android {
    namespace = "io.aoyuon.dsh.ui"
    compileSdk = 36
    defaultConfig { minSdk = 24 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
}

// The session page reads :domain only. :protocol stays behind it, so the UI cannot touch the wire.
dependencies {
    implementation(project(":domain"))
    api(project(":designsystem"))
    implementation("androidx.compose.material:material-icons-extended")
    implementation(platform("androidx.compose:compose-bom:2025.05.00"))
    implementation("androidx.compose.runtime:runtime")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.10.1")
    testImplementation("junit:junit:4.13.2")
    detektPlugins(project(":tools:detekt-rules"))
}
