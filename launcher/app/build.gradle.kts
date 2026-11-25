plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.firestick.home"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.firestick.home"
        minSdk = 25
        targetSdk = 28 // Fire OS 7 is Android 9
        versionCode = 1
        versionName = "0.1"
    }
    buildTypes { release { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("debug") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    lint { abortOnError = false; checkReleaseBuilds = false }
}
