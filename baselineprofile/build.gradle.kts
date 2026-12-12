// Generates the app's Baseline Profile (app/src/release/generated/baselineProfiles): the code of the start and the
// common screens is compiled ahead of time on install, so the app starts and scrolls faster from the first run.
// Run ONLY on an emulator (API 33+): ANDROID_SERIAL=emulator-5554 ./gradlew :app:generateBaselineProfile. It installs
// the release build under the release package name, so on a phone it would replace the installed app and its data.
plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.baselineprofile)
}

android {
    namespace = "cz.vymak.lampyris.baselineprofile"
    compileSdk = 37

    defaultConfig {
        minSdk = 28
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    targetProjectPath = ":app"
}

baselineProfile {
    useConnectedDevices = true
}

dependencies {
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.androidx.uiautomator)
    implementation(libs.androidx.benchmark.macro.junit4)
}
