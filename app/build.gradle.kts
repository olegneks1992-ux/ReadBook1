plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

dependencies {
    implementation("org.mozilla.geckoview:geckoview:162.0.20261214154921")
}

android {
    namespace = "com.oleg.readbook"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.oleg.readbook"
        minSdk = 23
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}
