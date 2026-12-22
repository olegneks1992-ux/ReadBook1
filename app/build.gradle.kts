plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

dependencies {
    implementation("org.mozilla.geckoview:geckoview:138.0.20250517143237")
}

android {
    namespace = "com.oleg.readbook"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.oleg.readbook"
        minSdk = 23
        targetSdk = 35
        versionCode = 2
        versionName = "1.1"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}
