plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.parcelize")
}

android {
    namespace = "com.oitx.tableconverter"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.oitx.tableconverter"
        minSdk = 24
        targetSdk = 34
        versionCode = 10200
        versionName = "1.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            // 真机主流 ABI；x86/x86_64 仿真 ABI 不打包（显著减小 APK）
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    buildTypes {
        debug {
            // Debug 签名由 Gradle 自动生成的调试密钥库完成；发布说明中明确标注 debug 状态
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
        buildConfig = true
    }
    lint {
        abortOnError = true
        warningsAsErrors = false
    }
    packaging {
        resources.excludes += setOf("META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/*.kotlin_module")
    }
    androidResources {
        // onnx 模型不压缩，便于运行时直接读取（模型位于仓库根 models/table，见 sourceSets）
        noCompress += "onnx"
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    sourceSets.getByName("main") {
        // 表格结构模型与许可说明直接进 APK assets（单一来源：仓库根 models/table）
        assets.srcDir(File(rootProject.projectDir.parentFile, "models/table"))
        // 第三方许可文本与署名清单随 APK 分发（Apache-2.0 §4 二进制再分发要求；单一来源：仓库根 licenses/）
        assets.srcDir(File(rootProject.projectDir.parentFile, "licenses"))
    }
}

dependencies {
    implementation(project(":core"))

    // ---- RapidOCR（RapidAI，Apache-2.0）：端侧 OCR，模型内置于 AAR assets ----
    implementation(files("libs/OcrLibrary-0.1.0-release.aar"))
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.13.1") // MIT
    implementation("org.opencv:opencv:4.10.0") // Apache-2.0
    implementation("com.orhanobut:logger:2.2.0") // Apache-2.0（OcrLibrary 日志依赖）

    // ---- RapidTable（RapidAI，Apache-2.0）：表格结构模型经 core 模块 + onnxruntime 推理 ----

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.activity:activity-ktx:1.9.2")
    implementation("androidx.exifinterface:exifinterface:1.3.7")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.13")
}
