plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.mobilefhotos.tv"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.mobilefhotos.tv"
        minSdk = 21
        targetSdk = 34
        versionCode = 18
        versionName = "4.6"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.media3:media3-exoplayer:1.2.1")
}
