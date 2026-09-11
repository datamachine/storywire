// Override AGP 9's built-in Kotlin (2.2.10) with the Kotlin version required by the
// latest AndroidX libraries (Compose BOM 2026.08.00 / core-ktx 1.19.0 use Kotlin 2.4 metadata).
buildscript {
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.10")
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}
