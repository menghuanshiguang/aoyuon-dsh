plugins {
    id("com.android.library")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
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
    testImplementation("junit:junit:4.13.2")
}
