import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    // Same id as the React Native app (and the Wear OS companion): the Data Layer API needs
    // an identical package name and signing certificate on phone and watch.
    namespace = "dev.bishnoi.forgelog.mobile"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.bishnoi.forgelog.mobile"
        minSdk = 24
        targetSdk = 36
        // Same as apps/mobile/app.json (android.versionCode / version).
        versionCode = 361000105
        versionName = "0.1.5"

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

/** Packages the exercise catalog straight from the shared source file, so there is no second copy. */
abstract class ExerciseCatalogAssets : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val catalog: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        catalog.get().asFile.copyTo(outputDir.file("exercises.seed.json").get().asFile, overwrite = true)
    }
}

val exerciseCatalogAssets = tasks.register<ExerciseCatalogAssets>("exerciseCatalogAssets") {
    group = "forgelog"
    description = "Copies the shared exercise catalog into the generated app assets."
    catalog.set(rootProject.layout.projectDirectory.file("../mobile/src/db/exercises.seed.json"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(exerciseCatalogAssets, ExerciseCatalogAssets::outputDir)
    }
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
