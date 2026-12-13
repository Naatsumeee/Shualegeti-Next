import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val gitCommitCount = runCatching {
    providers.exec {
        commandLine("git", "rev-list", "--count", "HEAD")
    }.standardOutput.asText.get().trim().toInt()
}.getOrDefault(0)
val generatedVersionCode = 1000 + gitCommitCount

android {
    namespace = "top.naatsumeee.shua.next"
    compileSdk = 35

    defaultConfig {
        applicationId = "top.naatsumeee.shua.next"
        minSdk = 26
        targetSdk = 35
        versionCode = generatedVersionCode
        versionName = "0.1.0"
    }

    val keystorePropsFile = (project.findProperty("keystorePropertiesFile") as String?)
        ?.let { file(it) }
        ?: rootProject.file("keystore.properties")
    val keystoreProps = Properties().apply {
        val f = keystorePropsFile
        if (f.exists()) f.inputStream().use { load(it) }
    }
    val hasReleaseKey = keystoreProps.getProperty("storePassword").isNullOrBlank().not()

    val abiOverride = (project.findProperty("abiOverride") as String?)
        ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
    splits {
        abi {
            isEnable = true
            reset()
            include(*(abiOverride ?: listOf("arm64-v8a")).toTypedArray())
            isUniversalApk = false
        }
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = keystorePropsFile.parentFile.resolve(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (hasReleaseKey) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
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
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        resources.excludes += "/META-INF/DEPENDENCIES"
        resources.excludes += listOf(
            "org/bouncycastle/pqc/crypto/picnic/lowmc.properties",
            "org/bouncycastle/pqc/crypto/sike/p751.properties",
            "org/bouncycastle/pqc/crypto/sike/p610.properties",
            "org/bouncycastle/pqc/crypto/sike/p503.properties",
            "org/bouncycastle/pqc/crypto/sike/p434.properties"
        )
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }
}

run {
    val androidExt = project.extensions.getByName("android")
        as com.android.build.gradle.AppExtension
    androidExt.applicationVariants.configureEach {
        if (buildType.name != "release") return@configureEach
        val vn = versionName
        outputs.configureEach {
            @Suppress("DEPRECATION")
            val impl = this as com.android.build.gradle.internal.api.BaseVariantOutputImpl
            val abi = impl.filters
                .firstOrNull { it.filterType.toString().equals("ABI", ignoreCase = true) }
                ?.identifier ?: "universal"
            impl.outputFileName = "Shualegeti-Next-$abi-$vn.apk"
        }
    }
}

dependencies {
    implementation(project(":core-contract"))
    implementation(project(":core-data"))
    implementation(project(":core-llm"))
    implementation(project(":core-ui"))
    implementation(project(":pack-ocr"))
    implementation(project(":plugin-runtime"))
    implementation(project(":feature-study"))
    implementation(project(":feature-knowledge"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.work.runtime)

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(kotlin("test"))
    testImplementation(libs.robolectric)
}
