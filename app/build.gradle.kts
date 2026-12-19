plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.reelmeter"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.reelmeter"
        minSdk = 26
        targetSdk = 34
        versionCode = 2
        versionName = "2.0"
    }

    // Fixed key, so each new build installs as an update over the last one.
    signingConfigs {
        create("fixed") {
            storeFile = file("reelmeter.jks")
            storePassword = "reelmeter"
            keyAlias = "reelmeter"
            keyPassword = "reelmeter"
        }
    }

    buildTypes {
        debug { signingConfig = signingConfigs.getByName("fixed") }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("fixed")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
