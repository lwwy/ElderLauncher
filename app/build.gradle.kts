import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.elderlauncher"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.elderlauncher"
        minSdk = 24
        targetSdk = 34
        versionCode = 53
        versionName = "1.5.5"

        // 只保留测试机使用的 arm64-v8a ABI，避免打入其他架构的 native so。
        // 只保留 arm64-v8a（测试机小米 25053RT47C 即 arm64），可再砍掉约 19MB。
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    // 签名密钥与密码放在仓库根目录的 keystore.properties（已被 .gitignore 排除，绝不提交）。
    // release 用 elderSign（本地密钥）；没有该文件时 release 产出未签名包。
    val keystoreProps = Properties()
    val keystorePropsFile = rootProject.file("keystore.properties")
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use { keystoreProps.load(it) }
    }
    val hasReleaseKey = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
        .all { !keystoreProps.getProperty(it).isNullOrBlank() }

    signingConfigs {
        // 固定的 debug 签名证书（app/debug.keystore，标准 Android Debug 自签名，已提交到仓库）。
        // 关键：CI 每次都是全新 runner，若依赖系统默认 debug 签名，keystore 会被重新生成、
        // 证书每次都不同，导致新 APK 无法覆盖安装（提示「签名不同」）。这里固定为仓库内证书，
        // 保证本地与 CI、以及历次 CI 产物的签名完全一致，可互相覆盖安装。
        create("debugKey") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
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
            // 始终使用仓库内固定 debug 证书：本地与 CI、历次构建签名一致，可覆盖安装。
            signingConfig = signingConfigs.getByName("debugKey")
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

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.11.1")
    testImplementation("androidx.test:core:1.5.0")
}
