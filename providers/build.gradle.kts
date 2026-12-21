plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}
android { namespace = "app.mediapilot.providers"; compileSdk = 35; defaultConfig { minSdk = 28 } }
dependencies { implementation(project(":core")) }
