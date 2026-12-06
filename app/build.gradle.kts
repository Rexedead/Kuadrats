plugins {
    id("com.android.application")
}

android {
    namespace = "com.example.squadratskaroo"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.example.squadratskaroo"
        minSdk = 26
        targetSdk = 37
        versionCode = 2
        versionName = "1.1.0"
    }

    // Built-in Kotlin uses targetCompatibility as the Kotlin jvmTarget.
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("io.hammerhead:karoo-ext:1.1.10")
    implementation("androidx.webkit:webkit:1.18.0")
}
