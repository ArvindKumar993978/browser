plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.arvind.orbitbrowser"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.arvind.orbitbrowser"
        minSdk = 26
        targetSdk = 35
        versionCode = 12
        versionName = "0.1.12"
    }

    val ksPath = System.getenv("ORBIT_KEYSTORE_PATH")
    val ksPass = System.getenv("ORBIT_KEYSTORE_PASSWORD")
    val ksAlias = System.getenv("ORBIT_KEY_ALIAS")
    val keyPass = System.getenv("ORBIT_KEY_PASSWORD")
    val hasReleaseSigning =
        !ksPath.isNullOrBlank() &&
            file(ksPath).exists() &&
            !ksPass.isNullOrBlank() &&
            !ksAlias.isNullOrBlank() &&
            !keyPass.isNullOrBlank()

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(ksPath!!)
                storePassword = ksPass
                keyAlias = ksAlias
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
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

dependencies {
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
}
