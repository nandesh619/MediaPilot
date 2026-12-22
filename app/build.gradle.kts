plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val buildNumber = providers.gradleProperty("buildNumber").orElse("local").get()
val gitSha = providers.gradleProperty("gitSha").orElse("local").get().take(12)
val signingStoreFile = providers.gradleProperty("mediaPilotStoreFile").orNull
val signingStorePassword = providers.gradleProperty("mediaPilotStorePassword").orNull
val signingKeyAlias = providers.gradleProperty("mediaPilotKeyAlias").orNull
val signingKeyPassword = providers.gradleProperty("mediaPilotKeyPassword").orNull

android {
    namespace = "app.mediapilot"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.mediapilot"
        minSdk = 28
        targetSdk = 35
        versionCode = 4
        versionName = "0.4.0"
        buildConfigField("String", "BUILD_NUMBER", "\"$buildNumber\"")
        buildConfigField("String", "GIT_SHA", "\"$gitSha\"")
    }
    signingConfigs {
        if (
            !signingStoreFile.isNullOrBlank() &&
            !signingStorePassword.isNullOrBlank() &&
            !signingKeyAlias.isNullOrBlank() &&
            !signingKeyPassword.isNullOrBlank()
        ) {
            create("mediaPilot") {
                storeFile = file(signingStoreFile)
                storePassword = signingStorePassword
                keyAlias = signingKeyAlias
                keyPassword = signingKeyPassword
            }
        }
    }
    buildTypes {
        getByName("debug") {
            if (signingConfigs.findByName("mediaPilot") != null) {
                signingConfig = signingConfigs.getByName("mediaPilot")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}
dependencies {
    implementation(project(":core"))
    implementation(project(":tmdb"))
    implementation(project(":providers"))
    implementation(project(":torrent"))
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("io.ktor:ktor-server-core-jvm:2.3.12")
    implementation("io.ktor:ktor-server-cio-jvm:2.3.12")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation(platform("androidx.compose:compose-bom:2025.05.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
