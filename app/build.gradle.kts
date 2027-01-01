@file:Suppress("UnstableApiUsage")

import java.util.Properties

plugins {
    id("com.android.application")
    kotlin("android")
    alias(libs.plugins.hilt)
    alias(libs.plugins.kotlin.ksp)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "com.zionhuang.music"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "com.aistudio.innertune.vntqpk"
        minSdk = 24
        targetSdk = 35
        versionCode = 34
        versionName = "0.5.18"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        // Release signing: `keystore.properties` in the repo root (storeFile, storePassword,
        // keyAlias, keyPassword) or RELEASE_KEYSTORE_FILE / RELEASE_KEYSTORE_PASSWORD /
        // RELEASE_KEY_ALIAS / RELEASE_KEY_PASSWORD environment variables. Without either the
        // release APK is built unsigned (and cannot be installed until signed).
        val keystoreProperties = Properties().apply {
            val file = rootProject.file("keystore.properties")
            if (file.exists()) file.inputStream().use { load(it) }
        }
        fun signingProperty(key: String, env: String): String? =
            keystoreProperties.getProperty(key) ?: System.getenv(env)
        val releaseStoreFile = signingProperty("storeFile", "RELEASE_KEYSTORE_FILE")
        if (!releaseStoreFile.isNullOrBlank()) {
            create("release") {
                storeFile = rootProject.file(releaseStoreFile)
                storePassword = signingProperty("storePassword", "RELEASE_KEYSTORE_PASSWORD")
                keyAlias = signingProperty("keyAlias", "RELEASE_KEY_ALIAS")
                keyPassword = signingProperty("keyPassword", "RELEASE_KEY_PASSWORD")
            }
        }

        // CI (see .github/workflows/build.yml) supplies the debug signing key through these
        // variables; a checkout with a local debug.keystore keeps using it, and a clean clone
        // without either falls back to AGP's default debug signing (see buildTypes.debug).
        val envKeystore = System.getenv("MUSIC_DEBUG_KEYSTORE_FILE")
        val envStorePassword = System.getenv("MUSIC_DEBUG_SIGNING_STORE_PASSWORD")
        if (!envKeystore.isNullOrBlank() && !envStorePassword.isNullOrBlank()) {
            create("debugConfig") {
                storeFile = file(envKeystore)
                storePassword = envStorePassword
                keyAlias = System.getenv("MUSIC_DEBUG_SIGNING_KEY_ALIAS") ?: "debug"
                keyPassword = System.getenv("MUSIC_DEBUG_SIGNING_KEY_PASSWORD") ?: "android"
            }
        } else if (file("${rootDir}/debug.keystore").exists()) {
            create("debugConfig") {
                storeFile = file("${rootDir}/debug.keystore")
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            isCrunchPngs = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            signingConfig = signingConfigs.findByName("debugConfig") ?: signingConfigs.getByName("debug")
            applicationIdSuffix = ".debug"
        }
    }
    // Per-ABI APKs: the bundled ML Kit Translate libraries take ~16 MB per ABI, so a
    // universal APK is ~72 MB while the arm64-v8a split is ~24 MB. x86_64 is kept for
    // emulators; release.sh publishes the two phone ABIs.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    kotlin {
        jvmToolchain(21)
    }
    kotlinOptions {
        freeCompilerArgs = freeCompilerArgs + "-Xcontext-receivers"
        jvmTarget = "21"
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.isReturnDefaultValues = true
    }
    // avoid DEPENDENCY_INFO_BLOCK for IzzyOnDroid
    dependenciesInfo {
        // Disables dependency metadata when building APKs.
        includeInApk = false
        // Disables dependency metadata when building Android App Bundles.
        includeInBundle = false
    }
    lint {
        lintConfig = file("lint.xml")
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.guava)
    implementation(libs.coroutines.guava)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")
    implementation(libs.concurrent.futures)
    implementation(libs.documentfile)

    implementation(libs.activity)
    implementation(libs.navigation)
    implementation(libs.hilt.navigation)
    implementation(libs.datastore)

    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.util)
    implementation(libs.compose.ui.tooling)
    implementation(libs.compose.animation)
    implementation(libs.compose.animation.graphics)
    implementation(libs.compose.reorderable)

    implementation(libs.viewmodel)
    implementation(libs.viewmodel.compose)

    implementation(libs.material3)
    implementation(libs.palette)
    implementation(projects.materialColorUtilities)
    implementation(libs.squigglyslider)

    implementation(libs.coil)
    // Serialization for kotlinx
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.0")
    // Material icons (extended) for Compose
    implementation("androidx.compose.material:material-icons-extended:1.6.8")

    implementation(libs.shimmer)

    implementation(libs.media3)
    implementation(libs.media3.session)
    implementation(libs.media3.okhttp)

    implementation(libs.room.runtime)
    ksp(libs.room.compiler)
    implementation(libs.room.ktx)

    implementation(libs.apache.lang3)

    implementation(libs.hilt)
    ksp(libs.hilt.compiler)

    implementation(projects.innertube)
    implementation(projects.kugou)
    implementation(projects.lrclib)
    implementation(projects.kizzy)

    implementation(libs.ktor.client.core)

    coreLibraryDesugaring(libs.desugaring)

    implementation(libs.mlkit.language.id)
    implementation(libs.mlkit.translate)
    implementation(libs.opencc4j)

    implementation(libs.timber)

    testImplementation(libs.junit)
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
}
