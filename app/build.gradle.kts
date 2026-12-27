import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 正式签名只从本机读取；未配置时生成未签名 Release，禁止冒用 Debug 签名。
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
        versionCode = 139178131
        versionName = "1.3.91.78.131"
        buildConfigField("long", "BUILD_TIME_MS", "${System.currentTimeMillis()}L")
    }

    signingConfigs {
        // 固定测试签名：与 Android Studio 默认 debug key 一致，IDE／命令行／代理共用同一把，
        // 避免不同构建环境各自生成 debug.keystore 导致覆盖安装报“签名冲突”。
        // 该 key 只用于 debug/测试包，正式版仍走 keystore.properties 里的 release key。
        create("test") {
            storeFile = rootProject.file("keystore/miaomiao-test.jks")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (keystoreProps.containsKey("storeFile") && keystoreProps.containsKey("keyAlias")) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword", "")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword", "")
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("test")
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    // MediaPlayer streams packaged clips through AssetFileDescriptor, without copying to storage.
    androidResources { noCompress += "mp4" }
    buildFeatures { buildConfig = true }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.drawerlayout:drawerlayout:1.1.1")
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

// Debug is the independent experimental line; release keeps the fixed public version.
androidComponents {
    onVariants(selector().withBuildType("debug")) { variant ->
        variant.outputs.forEach { output ->
            val testCode = providers.gradleProperty("testBuild").orElse("1044").get().toInt()
            require(testCode in 1001..9999) { "testBuild must be 1001..9999 (below release 139178131)" }
            output.versionName.set("1.0.${testCode - 1000}")
            output.versionCode.set(testCode)
        }
    }
}
