plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

// The project folder may be synced by OneDrive, which locks files mid-build. Build output goes elsewhere.
val outputRoot = System.getenv("LOCALAPPDATA")?.let { File(it, "FileManagerPro-build") }
if (outputRoot != null) allprojects { layout.buildDirectory.set(File(outputRoot, name)) }
