import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    // Same id as the released app (and the Wear OS companion): the Data Layer API needs
    // an identical package name and signing certificate on phone and watch.
    namespace = "dev.bishnoi.forgelog.mobile"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.bishnoi.forgelog.mobile"
        minSdk = 24
        targetSdk = 36
        // Scheme: [targetSdk:2][formFactor:1][version:6], see apps/wearos/app/build.gradle.kts. Phones are
        // form factor 1. The Release workflow names the GitHub release after versionName.
        versionCode = 361000300
        versionName = "0.3.0"

        androidResources.localeFilters += "en"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // `-Pforgelog.abis=arm64-v8a` builds for specific ABIs only (default: all of them).
        providers.gradleProperty("forgelog.abis").orNull?.let { ndk.abiFilters += it.split(",") }
    }

    signingConfigs {
        // `debug` is AGP's built-in config (~/.android/debug.keystore, created on demand).
        create("release") {
            val storeFilePath = System.getenv("FORGELOG_RELEASE_STORE_FILE")
            if (storeFilePath != null) {
                storeFile = file(storeFilePath)
                storePassword = System.getenv("FORGELOG_RELEASE_STORE_PASSWORD")
                keyAlias = System.getenv("FORGELOG_RELEASE_KEY_ALIAS")
                keyPassword = System.getenv("FORGELOG_RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = if (System.getenv("FORGELOG_RELEASE_STORE_FILE") != null) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }

    testOptions {
        unitTests {
            // Robolectric needs merged resources and the manifest to host Compose tests.
            isIncludeAndroidResources = true
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

composeCompiler {
    // Treat the immutable domain models in :core and the read-only collection interfaces as
    // stable so composables taking them skip recomposition.
    stabilityConfigurationFiles.add(layout.projectDirectory.file("stability_config.conf"))
}

dependencies {
    implementation(project(":core"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.play.services.wearable)
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    // Desktop SQLite binaries, so screen tests use a real database without a device.
    testRuntimeOnly(libs.androidx.sqlite.bundled.jvm)

    debugImplementation(platform(libs.androidx.compose.bom))
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
