import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// The private signing key stays out of git. Losing it means updates can no longer be installed over the app.
// -PsigningDir=... points a second checkout at it without copying the key.
val signingDir = rootProject.file(findProperty("signingDir") ?: "signing")
val signingProperties = Properties().apply {
    signingDir.resolve("keystore.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

android {
    namespace = "app.filemanagerpro"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "app.filemanagerpro"
        minSdk = 30
        targetSdk = 36
        versionCode = 6
        versionName = "0.5.0"
        // Phones only need arm64. The emulator needs x86_64: build with -Pemulator.
        ndk { abiFilters += if (project.hasProperty("emulator")) listOf("x86_64") else listOf("arm64-v8a") }
    }
    signingConfigs {
        create("release") {
            storeFile = signingDir.resolve("filemanagerpro.jks")
            storePassword = signingProperties.getProperty("password")
            keyAlias = "filemanagerpro"
            keyPassword = signingProperties.getProperty("password")
        }
    }
    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        aidl = true
    }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":engine"))
    implementation(project(":office"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.coil.compose)
    implementation(libs.coil.video)
    implementation(libs.coroutines.android)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.ui)
    implementation(libs.libarchive)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
}
