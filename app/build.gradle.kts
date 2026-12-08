plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.kakuritu.wingrdpad.vol2"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.kakuritu.wingrdpad.vol2"
        minSdk = 28
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0-proto"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}
