import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Pure Kotlin shared by the phone app (:app) and the watch app (:wear): the domain model and repository contracts,
// number and date formatting in the UI language (AppTexts) and the phone ↔ watch protocol. No Android APIs.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    // @StringRes on the text ids of AppTexts; the ids themselves come from the app modules' R classes.
    api(libs.androidx.annotation)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}
