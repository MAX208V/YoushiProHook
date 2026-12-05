plugins {
    id("com.android.application")
    kotlin("android")
}

android {
    namespace = "com.fix.youshipro"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.fix.youshipro"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
        }
        debug {
            isMinifyEnabled = false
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

repositories {
    mavenCentral()
    google()
    maven("https://api.xposed.info/")
}

dependencies {
    compileOnly("de.robv.android.xposed:api:82")
}
