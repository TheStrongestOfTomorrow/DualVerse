plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
}

// Stable signing identity so every release installs over the previous one.
// Android refuses to install unsigned APKs ("App not installed"), and the
// signature must stay identical across releases so installs update in place.
// CI materializes the keystore from the DV_KEYSTORE_B64 repository secret and
// exports DV_KEYSTORE_PATH (plus DV_STORE_PASSWORD / DV_KEY_ALIAS /
// DV_KEY_PASSWORD). Locally, drop keystore/dualverse.keystore into the repo.
// With neither present the build falls back to auto-debug signing, which is
// fine for local development.
val dvKeystore = rootProject.file(
    providers.environmentVariable("DV_KEYSTORE_PATH").orNull ?: "keystore/dualverse.keystore"
)

android {
    namespace = "com.dualverse"
    compileSdk = 36
    // Pin to the NDK preinstalled on GitHub's ubuntu-24.04 runners so CI never
    // has to download the ~2.75 GB NDK (and we don't need to cache it, which
    // previously blew the 10 GB repo cache quota and caused tar/restore warnings).
    ndkVersion = "27.3.13750724"

    signingConfigs {
        if (dvKeystore.exists()) {
            create("dvRelease") {
                storeFile = dvKeystore
                storePassword = providers.environmentVariable("DV_STORE_PASSWORD").orElse("dualverse").get()
                keyAlias = providers.environmentVariable("DV_KEY_ALIAS").orElse("dualverse").get()
                keyPassword = providers.environmentVariable("DV_KEY_PASSWORD").orElse("dualverse").get()
            }
        }
    }

    defaultConfig {
        applicationId = "com.dualverse"
        minSdk = 26
        targetSdk = 36
        versionCode = 3
        versionName = "1.2.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17", "-O3")
                arguments += listOf("-DANDROID_STL=c++_shared")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Signed release => app-release.apk (installable) instead of
            // app-release-unsigned.apk, which Android refuses to install.
            if (dvKeystore.exists()) {
                signingConfig = signingConfigs.getByName("dvRelease")
            }
        }
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
            // Sign CI "beta" (debug) builds with the same stable key so each
            // release can be installed over the previous one. Without this,
            // every CI run generates a fresh debug.keystore and upgrades fail
            // with "App not installed" (signature mismatch).
            if (dvKeystore.exists()) {
                signingConfig = signingConfigs.getByName("dvRelease")
            }
        }
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // Core Android
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)

    // Material Components for XML themes
    implementation(libs.google.material)

    // Compose BOM
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    // Navigation
    implementation(libs.androidx.navigation.compose)

    // Lifecycle
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // Hilt Dependency Injection (KSP)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)

    // Room Database (KSP) - used by AccountManager persistence (planned)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // Work Manager + Hilt integration
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    // Coroutines
    implementation(libs.kotlinx.coroutines.android)

    // Logging
    implementation(libs.timber)

    // Testing
    testImplementation(libs.junit)

    // Debug
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
