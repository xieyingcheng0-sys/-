plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 正式签名密钥：仅当 app/release.keystore 存在时启用（云端 CI 生成，本地无密钥也不影响编译）
val releaseKeystore = file("release.keystore")
val hasReleaseKey = releaseKeystore.exists()

android {
    namespace = "com.example.remotecontrol"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.remotecontrol"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0"
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = System.getenv("KEYSTORE_PASSWORD") ?: "remotecontrol123"
                keyAlias = System.getenv("KEY_ALIAS") ?: "remotecontrol"
                keyPassword = System.getenv("KEY_PASSWORD") ?: "remotecontrol123"
            }
        }
    }

    buildTypes {
        getByName("release") {
            // release 不带 android:debuggable 且用自签证书，避免 Play Protect
            // 把 AOSP 公开 debug key 签的包判为可疑应用而硬拦截
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasReleaseKey) {
                signingConfig = signingConfigs.getByName("release")
            }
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
        viewBinding = true
        // AGP 8.x 默认不编译 AIDL，Shizuku 的 shell 服务需要
        aidl = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // WebRTC (Google official AAR)
    implementation("org.webrtc:google-webrtc:1.0.32006")

    // 无线调试 / Shizuku：拿到 shell(uid 2000) 权限后直接用 input 命令注入，
    // 与 DD-Remote 一致，不需要用户手动开启无障碍服务
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    // Signaling / local HTTP
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.json:json:20240303")

    // Tailscale AAR (placed in app/libs/ after gomobile build) — optional for now
    // implementation(files("libs/libtailscale.aar"))
}
