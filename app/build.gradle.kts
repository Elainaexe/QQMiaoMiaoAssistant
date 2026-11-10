import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 正式签名：从根目录 keystore.properties 读取（文件不存在则退回 debug 签名，方便本地调试）
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) FileInputStream(f).use { load(it) }
}

android {
    namespace = "com.miaomiao.assistant"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.miaomiao.assistant.basic"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "2.0"
        buildConfigField("long", "BUILD_TIME_MS", "${System.currentTimeMillis()}L")
    }

    signingConfigs {
        if (keystoreProps.containsKey("storeFile") && keystoreProps.containsKey("keyAlias")) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword", "")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword", "")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // 有 keystore.properties 就用正式签名，否则退回 debug 签名（仍能出包）
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures { buildConfig = true }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    // Shizuku（路线 2：免 root 的 adb-shell 级能力，用于假息屏/解锁/input 兜底）
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    // aidl 必须显式声明：ShizukuBridge 直接使用了 moe.shizuku.server.IShizukuService /
    // IShizukuService.newProcess()，这两个类型只由 aidl 这个 artifact 提供。
    // 以前只靠 api/provider 传递依赖带进来 —— 上游一旦调整传递依赖（或开了依赖约束/裁剪），
    // 编译会直接报 "unresolved reference: server"，而且这种失败很难一眼看出原因。
    implementation("dev.rikka.shizuku:aidl:13.1.5")
}
