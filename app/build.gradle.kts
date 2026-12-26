import java.util.Properties

plugins {
    id("com.android.application") version "8.7.3"
    id("org.jetbrains.kotlin.android") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}

// Release 签名配置：优先读仓库根目录未入库的 keystore.properties，其次读环境变量
// （SIPHON_KEYSTORE_FILE / SIPHON_KEYSTORE_PASSWORD / SIPHON_KEY_ALIAS / SIPHON_KEY_PASSWORD）。
// 未提供时 release 仍可构建（产出未签名 APK），debug 构建与 CI 不受影响。
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(key: String, env: String): String? =
    (keystoreProps.getProperty(key) ?: System.getenv(env))?.takeIf { it.isNotBlank() }

val releaseStoreFile = signingValue("storeFile", "SIPHON_KEYSTORE_FILE")
val releaseStorePass = signingValue("storePassword", "SIPHON_KEYSTORE_PASSWORD")
val releaseKeyAlias = signingValue("keyAlias", "SIPHON_KEY_ALIAS")
val releaseKeyPass = signingValue("keyPassword", "SIPHON_KEY_PASSWORD")
val hasReleaseSigning = releaseStoreFile != null && releaseStorePass != null &&
    releaseKeyAlias != null && releaseKeyPass != null

android {
    namespace = "com.hagimelab.siphon"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.hagimelab.siphon"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.0.1"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = rootProject.file(releaseStoreFile!!)
                storePassword = releaseStorePass
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPass
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    // 扫码导入：CameraX 预览 + ZXing 解码
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")
    implementation("com.google.zxing:core:3.5.3")
    // bridge 的 gomobile 产物（jni 库由 AGP 从 AAR 内自动合并，无需 jniLibs.srcDirs）
    implementation(files("libs/bridge.aar"))

    testImplementation("junit:junit:4.13.2")
    // 本地 JVM 单测需要可执行的 org.json 实现（android.jar 里的是 stub）
    testImplementation("org.json:json:20240303")
}