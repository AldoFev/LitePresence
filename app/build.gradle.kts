plugins {
    id("com.android.application")
}

android {
    namespace = "dev.litepresence"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.litepresence"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Tanda tangan debug supaya APK rilis langsung bisa dipasang tanpa keystore sendiri.
            // Untuk distribusi sungguhan, ganti dengan keystore milikmu sendiri.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}
