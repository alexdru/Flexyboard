plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.flexyboard.editorfixture"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.flexyboard.editorfixture"
        minSdk = 31
        targetSdk = 36
        testInstrumentationRunner = "com.flexyboard.editorfixture.EditorInstrumentation"
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.foundation:foundation:1.8.3")
}
