plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "app.radar.alert"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.radar.alert"
        minSdk = 26
        targetSdk = 35
        versionCode = 11
        versionName = "2.0"
    }
    // Release signing: the key comes from environment variables (GitHub secrets in CI),
    // so every published version has the same signature and installs as an update.
    val ksFile = System.getenv("RADAR_KEYSTORE_FILE")?.let { file(it) }
    signingConfigs {
        if (ksFile != null && ksFile.exists()) create("release") {
            storeFile = ksFile
            storePassword = System.getenv("RADAR_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("RADAR_KEY_ALIAS") ?: "radar"
            keyPassword = System.getenv("RADAR_KEYSTORE_PASSWORD")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }
    lint { checkReleaseBuilds = false }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    implementation("androidx.car.app:app:1.4.0")
    implementation("com.google.android.gms:play-services-location:21.3.0")
}
