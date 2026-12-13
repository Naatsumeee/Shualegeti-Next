plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "top.naatsumeee.shua.next.ocr"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    api(project(":core-contract"))
    api(project(":core-data"))
    implementation(project(":ocrlibrary"))
    api(libs.mlkit.text.chinese)
    api(libs.pdfbox.android)
    api(libs.androidx.work.runtime)
    api(libs.tink.android)

    testImplementation(kotlin("test"))
    testImplementation(libs.robolectric)
}
