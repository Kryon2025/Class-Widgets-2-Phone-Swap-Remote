plugins {
    id("com.android.application") version "8.13.2"
}

android {
    namespace = "com.kryon.cw2phone"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.kryon.cw2phone"
        minSdk = 31
        targetSdk = 34
        versionCode = 12
        versionName = "0.6.0-beta.6"
        ndk {
            // 液态玻璃库自带 arm 原生加速库；真机 arm64/armv7 使用
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        create("cw2") {
            storeFile = file("tools/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("cw2")
        }
        debug {
            signingConfig = signingConfigs.getByName("cw2")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets["main"].apply {
        manifest.srcFile("AndroidManifest.xml")
        java.srcDirs("src")
        res.srcDirs("res")
    }

    // 仅用于 x86_64 模拟器预览：库的 .so 只带 arm ABI，模拟器安装前去掉 lib 目录（AGSL 管线不需要 .so）。
    // 真机 release / debug 默认构建仍带 arm64-v8a / armeabi-v7a 原生库。
    if (project.hasProperty("emu")) {
        packaging {
            jniLibs {
                excludes += listOf("**")
            }
        }
    }
}

dependencies {
    implementation("com.github.QWEA0:liquidglass:v2.0.11")
    // 应用内更新下载完成后通过 FileProvider 把私有目录里的 APK 授权给系统安装器
    implementation("androidx.core:core:1.17.0")
}
