plugins {
    id("com.android.application") version "8.10.1"
}

android {
    namespace = "io.aoyuon.dsh.engine"
    compileSdk = 35
    ndkVersion = "27.2.12479018"
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { buildConfig = true }
    packaging { jniLibs.useLegacyPackaging = true }
    sourceSets.getByName("main").assets.srcDir("generated/dsh-assets")

    defaultConfig {
        applicationId = "io.aoyuon.dsh.engine"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        externalNativeBuild {
            cmake { arguments += "-DANDROID_STL=c++_shared" }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
}

// The M1 smoke APK is the composition root. Its Activity only calls :domain.
dependencies {
    implementation(project(":domain"))
    implementation(project(":ui"))
}
