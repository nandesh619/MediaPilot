plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val buildNumber = providers.gradleProperty("buildNumber").orElse("local").get()
val gitSha = providers.gradleProperty("gitSha").orElse("local").get().take(12)
val tmdbApiKey = providers.environmentVariable("TMDB_API_KEY").orElse("").get()
val escapedTmdbApiKey = tmdbApiKey.replace("\\", "\\\\").replace("\"", "\\\"")

val ciKeystorePath = System.getenv("MEDIAPILOT_KEYSTORE_PATH")
val ciKeystorePassword = System.getenv("MEDIAPILOT_KEYSTORE_PASSWORD")
val ciKeyAlias = System.getenv("MEDIAPILOT_KEY_ALIAS")
val ciKeyPassword = System.getenv("MEDIAPILOT_KEY_PASSWORD")
val hasCiSigning = listOf(ciKeystorePath, ciKeystorePassword, ciKeyAlias, ciKeyPassword)
    .all { !it.isNullOrBlank() }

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
        buildConfigField("String", "TMDB_API_KEY", "\"$escapedTmdbApiKey\"")
    }
    signingConfigs {
        if (hasCiSigning) {
            create("ciStable") {
                storeFile = file(ciKeystorePath!!)
                storePassword = ciKeystorePassword
                keyAlias = ciKeyAlias
                keyPassword = ciKeyPassword
            }
        }
    }
    buildTypes {
        getByName("debug") {
            if (hasCiSigning) signingConfig = signingConfigs.getByName("ciStable")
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
    implementation(project(":logging"))
    implementation(project(":tmdb"))
    implementation(project(":providers"))
    implementation(project(":indexer"))
    implementation(project(":torrent"))
    implementation(project(":library"))
    implementation(project(":server"))
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation(platform("androidx.compose:compose-bom:2025.05.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
