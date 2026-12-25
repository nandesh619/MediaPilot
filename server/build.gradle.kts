plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.mediapilot.server"
    compileSdk = 35
    defaultConfig { minSdk = 28 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":logging"))
    implementation(project(":tmdb"))
    implementation(project(":providers"))
    implementation(project(":indexer"))
    implementation(project(":torrent"))
    implementation(project(":library"))
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation("androidx.documentfile:documentfile:1.0.1")
    api("io.ktor:ktor-server-core-jvm:2.3.12")
    api("io.ktor:ktor-server-cio-jvm:2.3.12")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("io.ktor:ktor-server-test-host-jvm:2.3.12")
}
