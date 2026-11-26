plugins {
    id("com.android.application")
}

android {
    namespace = "com.example.clipboardinspector"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.clipboardinspector"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
