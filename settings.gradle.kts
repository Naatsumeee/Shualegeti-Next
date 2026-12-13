pluginManagement {
    repositories {
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        google()
        mavenCentral()
    }
}

rootProject.name = "Shualegeti-Next"
include(":core-contract")
include(":core-data")
include(":core-llm")
include(":core-ui")
include(":pack-ocr")
include(":plugin-runtime")
include(":feature-study")
include(":feature-knowledge")
include(":app")
include(":ocrlibrary")
project(":ocrlibrary").projectDir = file("rapidocr-src/OcrLibrary")
