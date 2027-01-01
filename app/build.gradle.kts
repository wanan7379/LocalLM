import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 本地签名配置：keystore.properties 与 *.jks 均被 .gitignore 忽略，不随仓库分发
// 统一签名文件放在 signing/android/，仓库内复用，不再每次重新生成
val keystorePropsFile = listOf(
    rootProject.file("keystore.properties"),
    rootProject.file("signing/android/keystore.properties"),
).firstOrNull { it.exists() } ?: rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        FileInputStream(keystorePropsFile).use { load(it) }
    }
}
val hasSigning = keystorePropsFile.exists() &&
    keystoreProps.getProperty("storeFile") != null &&
    rootProject.file(keystoreProps.getProperty("storeFile")).exists()

android {
    namespace = "io.locallm.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.locallm.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 27
        versionName = "0.10.1"

        ndk {
            // llama.cpp 原生二进制目前按 arm64 构建（覆盖绝大多数 Android 设备）
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        if (hasSigning) {
            create("locallm") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // 用固定密钥签名，保证后续版本可覆盖安装
            if (hasSigning) signingConfig = signingConfigs.getByName("locallm")
        }
        release {
            isMinifyEnabled = false
            signingConfig = if (hasSigning) signingConfigs.getByName("locallm")
            else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            // 必须解压到 nativeLibraryDir，原生可执行文件才允许被 exec
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jsoup:jsoup:1.18.1")
}
