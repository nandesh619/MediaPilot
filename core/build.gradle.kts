plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}
android { namespace = "app.mediapilot.core"; compileSdk = 35; defaultConfig { minSdk = 28 } }
dependencies { implementation("androidx.core:core-ktx:1.16.0") }
