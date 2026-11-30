plugins {
    id("com.android.application")
}

// The M3 device job ships to an arm64 phone and passes -PaoyuonAbi=arm64-v8a; the emulator jobs
// need x86_64 and pass nothing, so the default keeps both. Dropping x86_64 outright would break
// every AVD job on this repository.
val aoyuonAbis: List<String> = (findProperty("aoyuonAbi") as String?)
    ?.split(",")
    ?.map(String::trim)
    ?.filter(String::isNotEmpty)
    ?.takeIf(List<String>::isNotEmpty)
    ?: listOf("arm64-v8a", "x86_64")

android {
    namespace = "io.aoyuon.dsh.engine"
    compileSdk = 36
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
        ndk { abiFilters += aoyuonAbis }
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
