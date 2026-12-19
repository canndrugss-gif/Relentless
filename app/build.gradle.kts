plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.relentless.music"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.relentless.music"
        minSdk = 26
        targetSdk = 36
        versionCode = 10
        versionName = "1.7.0"
    }

    // Release signing comes from keystore.properties (kept out of git); without it the release is left unsigned.
    val keys = rootProject.file("keystore.properties").takeIf { it.exists() }?.readLines()
        ?.filter { '=' in it }?.associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
    signingConfigs {
        if (keys != null) create("release") {
            storeFile = file(keys.getValue("storeFile"))
            storePassword = keys.getValue("storePassword")
            keyAlias = keys.getValue("keyAlias")
            keyPassword = keys.getValue("keyPassword")
        }
    }

    buildTypes {
        release {
            if (keys != null) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // NewPipeExtractor uses java.time and java.nio APIs older Androids lack.
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation("net.java.dev.jna:jna:5.16.0@aar")
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.core:core-splashscreen:1.2.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")

    // Player, media notification and offline downloads
    val media3 = "1.11.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")

    // Network, JSON, images
    implementation("com.squareup.okhttp3:okhttp:5.5.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-guava:1.11.0")
    implementation("io.coil-kt.coil3:coil-compose:3.6.3")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.6.3")

    // Stream links when YouTube's direct answer has none (GPL-3.0)
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.26.5")
    // Runs yt-dlp's solver (assets/ejs) to unlock the links of age-restricted and Premium-only songs.
    implementation("androidx.javascriptengine:javascriptengine:1.1.1")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")

    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.compose.ui:ui-tooling-preview")
}
