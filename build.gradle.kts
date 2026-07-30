// AGP 9 has built-in Kotlin support, so the kotlin-android plugin is not applied.
// The Compose compiler plugin is still required whenever buildFeatures.compose is on.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
