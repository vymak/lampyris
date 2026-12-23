import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.baselineprofile)
}

// Optional release signing. app/keystore.properties and the keystore stay out of git; without them the release
// build is unsigned.
val keystore = Properties().apply {
    val file = rootProject.file("app/keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val keystoreFile = keystore.getProperty("storeFile")?.trim()?.takeIf { it.isNotEmpty() }

android {
    namespace = "cz.vymak.lampyris"
    compileSdk = 37

    defaultConfig {
        applicationId = "cz.vymak.lampyris"
        minSdk = 26
        targetSdk = 37
        // Google Play gets a code one higher than the APK on GitHub, so that its version installs over that one:
        // ./gradlew :app:bundleRelease :wear:bundleRelease -Plampyris.play. A release therefore adds 2.
        versionCode = 17
        if (providers.gradleProperty("lampyris.play").isPresent) versionCode = versionCode!! + 1
        versionName = "0.14.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("boolean", "PLUS_UNLOCKED", "false")
    }

    signingConfigs {
        if (keystoreFile != null) {
            create("release") {
                storeFile = file(keystoreFile)
                storePassword = keystore.getProperty("storePassword")
                keyAlias = keystore.getProperty("keyAlias")
                keyPassword = keystore.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            // Lampyris Plus without its simulated purchase, for screenshots and development (CONTRIBUTING.md).
            buildConfigField("boolean", "PLUS_UNLOCKED", "${providers.gradleProperty("lampyris.plusUnlocked").isPresent}")
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources {
        // UI languages: English in res/values is the default (fallback), Czech in res/values-cs. The filter drops the
        // other languages of the libraries, so the system list of app languages (Android 13+) offers only these.
        localeFilters += listOf("en", "cs")
        generateLocaleConfig = true
    }

    bundle {
        // The user picks the UI language in the app: every device needs all of them, not only its system languages.
        language { enableSplit = false }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.all {
            it.useJUnitPlatform()
            // Optional: directory with real API responses for SampleResponsesParsingTest (skipped when unset).
            System.getenv("FIREFLY_SAMPLES_DIR")?.let { dir -> it.environment("FIREFLY_SAMPLES_DIR", dir) }
            // Optional: LiveServerWriteTest and LiveServerParityTest write to the TEST server in test-server.env only when this is "1".
            System.getenv("FIREFLY_LIVE_TESTS")?.let { flag -> it.environment("FIREFLY_LIVE_TESTS", flag) }
            // Optional: another sequence of random work for LiveServerParityTest.
            System.getenv("FIREFLY_PARITY_SEED")?.let { seed -> it.environment("FIREFLY_PARITY_SEED", seed) }
            it.environment("FIREFLY_TEST_ENV_FILE", rootProject.file("test-server.env").absolutePath)
            // Live tests must always run, never come from the build cache.
            if (System.getenv("FIREFLY_LIVE_TESTS") == "1") it.outputs.upToDateWhen { false }
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.biometric)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    implementation(libs.androidx.profileinstaller)
    implementation(project(":core"))
    implementation(libs.play.services.wearable)
    implementation(libs.billing.ktx)
    implementation(libs.kotlinx.coroutines.play.services)
    "baselineProfile"(project(":baselineprofile"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    debugImplementation(libs.androidx.compose.ui.tooling)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
