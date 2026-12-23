plugins { id("com.android.application") version "9.4.1" }

android {
    namespace = "app.yomeru"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.yomeru"
        minSdk = 29 // Downloads can be written without a permission from here on
        targetSdk = 34 // 35 and up force edge-to-edge layouts
        versionCode = 1
        versionName = "0.1"
    }
    // Sideloaded, so the debug key will do. A release build converts faster than a debuggable one.
    buildTypes { release { signingConfig = signingConfigs["debug"] } }
}

dependencies {
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    testImplementation("junit:junit:4.13.2")
}
