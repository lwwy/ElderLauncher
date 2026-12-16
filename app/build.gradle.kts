import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// ===== 视频通话（腾讯云 TUICallKit）本地配置 =====
// SDKAppID 不敏感，直接写死；userId / userSig 属于身份凭证，从 local.properties 读取，
// 该文件已被 .gitignore 排除，绝不进仓库。未配置时用占位值，仍可编译（真机需填真实 userSig）。
val callProps = Properties()
val callPropsFile = rootProject.file("local.properties")
if (callPropsFile.exists()) {
    callPropsFile.inputStream().use { callProps.load(it) }
}
val callUserId = callProps.getProperty("video.call.userid", "elder_001")
val callUserSig = callProps.getProperty("video.call.sig", "")

android {
    namespace = "com.example.elderlauncher"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.elderlauncher"
        minSdk = 24
        targetSdk = 34
        versionCode = 31
        versionName = "1.2.17"

        // 视频通话身份配置：SDKAppID 为你提供的 1600179368；
        // userId/userSig 从本地 local.properties 读取（不进仓库）
        buildConfigField("int", "CALL_SDK_APP_ID", "1600179368")
        buildConfigField("String", "CALL_USER_ID", "\"$callUserId\"")
        buildConfigField("String", "CALL_USER_SIG", "\"$callUserSig\"")

        // TUICallKit/TRTC/IM 的 native so 默认含 5 种 ABI，包体可达 120MB。
        // 老人机几乎都是 arm64-v8a 或 armeabi-v7a，只保留这两种可显著减小安装包。
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    // 签名密钥与密码放在仓库根目录的 keystore.properties（已被 .gitignore 排除，绝不提交）。
    // 全新克隆 / CI 没有该文件时，debug 使用系统默认 debug 签名、release 产出未签名包，
    // 构建不会因缺少密钥而失败；本地配置了密钥则证书保持不变，可继续覆盖安装。
    val keystoreProps = Properties()
    val keystorePropsFile = rootProject.file("keystore.properties")
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use { keystoreProps.load(it) }
    }
    val hasReleaseKey = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
        .all { !keystoreProps.getProperty(it).isNullOrBlank() }

    signingConfigs {
        if (hasReleaseKey) {
            create("elderSign") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // R8：代码压缩 + 混淆 + 资源压缩（配合 proguard-rules.pro）
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfigs.findByName("elderSign")?.let { signingConfig = it }
        }
        debug {
            isMinifyEnabled = false
            signingConfigs.findByName("elderSign")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    // 让本地单元测试能读到真实资源（strings/layout），配合 Robolectric 做无设备验证
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    // AGP 8 默认不生成 BuildConfig；视频通话需要用它读取本地注入的 userId/userSig
    buildFeatures {
        buildConfig = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.activity:activity-ktx:1.8.2")
    // Material Design 3（Material You）
    implementation("com.google.android.material:material:1.12.0")

    // ===== 腾讯云 TUICallKit（一对一视频通话）=====
    // 采用官方源码 module 集成：module 内部已对齐 TRTC/IM/CallEngine 版本，
    // 无需手动拼凑 Maven 依赖（Maven 版 tuicallkit 的 POM 为空壳且 engine 版本线对不上）。
    api(project(":tuicallkit-kt"))

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.11.1")
    testImplementation("androidx.test:core:1.5.0")
}
