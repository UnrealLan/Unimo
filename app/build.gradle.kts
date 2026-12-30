// Unimo 修改：独立安装标识，运行时只使用 Android 平台与 Kotlin 标准库。
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val appId = providers.gradleProperty("unimoApplicationId")
    .orElse(providers.gradleProperty("scaffoldApplicationId"))
    .orElse("com.unimo.app").get()
require(appId != "io.github.nimogo") { "请选择与原版 NimoGo 不同的应用 ID" }

android {
    namespace = "io.github.yingdu"
    compileSdk = 36

    defaultConfig {
        applicationId = appId
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
