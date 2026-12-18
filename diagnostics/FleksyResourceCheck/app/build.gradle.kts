plugins { id("com.android.application") }

android {
    namespace = "dev.fleksy.resourcecheck"
    compileSdk = 36
    defaultConfig {
        applicationId = "dev.fleksy.resourcecheck"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
        ndk { abiFilters += "arm64-v8a" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes { release { isMinifyEnabled = false } }
}
