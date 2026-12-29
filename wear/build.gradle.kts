import java.util.Properties

// The Lampyris watch app (Wear OS): this month's figures, recent transactions and budgets from the phone app over the
// Wearable Data Layer, a tile and a complication. It never talks to the server and has no token. The phone and the
// watch see each other only with the same application id and the same signing key, so both mirror :app.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val keystore = Properties().apply {
    val file = rootProject.file("app/keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val keystoreFile = keystore.getProperty("storeFile")?.trim()?.takeIf { it.isNotEmpty() }

/** The phone app's versionCode (read from :app, so the two never drift apart). */
val phoneVersionCode: Int = Regex("""versionCode\s*=\s*(\d+)""")
    .find(rootProject.file("app/build.gradle.kts").readText())!!.groupValues[1].toInt()
val phoneVersionName: String = Regex("""versionName\s*=\s*"([^"]+)"""")
    .find(rootProject.file("app/build.gradle.kts").readText())!!.groupValues[1]

/**
 * How many times only the watch app was built again for the phone's versionCode: Google Play takes every code once. 0.20.0
 * needed it once, after 1000020 was rejected for text cut by the round edge with a larger font. Back to 0 with every new
 * versionCode.
 */
val watchRebuilds = 0

android {
    namespace = "cz.vymak.lampyris.watch"
    compileSdk = 37

    defaultConfig {
        applicationId = "cz.vymak.lampyris"
        minSdk = 33
        targetSdk = 36
        // Never the same as a phone APK of the same package (Google Play keeps one version code per package).
        versionCode = 1_000_000 + phoneVersionCode + watchRebuilds +
            if (providers.gradleProperty("lampyris.play").isPresent) 1 else 0
        versionName = phoneVersionName
    }

    signingConfigs {
        if (keystoreFile != null) {
            create("release") {
                // The keystore path in keystore.properties is relative to app/, like for the phone app.
                storeFile = rootProject.file("app").resolve(keystoreFile)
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
        localeFilters += listOf("en", "cs")
        generateLocaleConfig = true
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.all { it.useJUnitPlatform() }
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.wear.compose.material3)
    implementation(libs.androidx.wear.compose.foundation)
    implementation(libs.androidx.wear.compose.navigation)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.wear.tiles)
    implementation(libs.androidx.wear.protolayout.material3)
    implementation(libs.androidx.wear.complications.data.source.ktx)
    implementation(libs.androidx.concurrent.futures.ktx)
    implementation(libs.play.services.wearable)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.kotlinx.serialization.json)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
