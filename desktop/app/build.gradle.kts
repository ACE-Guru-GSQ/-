import org.jetbrains.compose.desktop.application.dsl.TargetFormat

// 桌面应用层（Compose Multiplatform Desktop）：
//   - 依赖 :shared（Kotlin 核心：模板解析 / 识别决策 / 表格还原 / XLSX / CSV / 历史编解码）
//   - OCR：RapidOCR4j（Apache-2.0，纯 Java ONNX Runtime + OpenCV；PP-OCRv4 模型随 jar 分发）
//   - 表格结构：SLANet（onnxruntime，模型来自仓库根 models/table，单一来源，作为资源打进应用）
//   - 许可文本与署名清单（仓库根 licenses/）同样作为资源随应用分发（Apache-2.0 §4）
plugins {
    kotlin("jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

kotlin {
    jvmToolchain(17)
}

compose {
    desktop {
        application {
            mainClass = "com.oitx.tableconverter.desktop.MainKt"
            nativeDistributions {
                // 便携版由 createDistributable 产出（app/ 目录，解压即用，内含 jpackage 运行时）；MSI 为可选安装包
                targetFormats(TargetFormat.Msi)
                packageName = "OfflineTableConverter"
                packageVersion = "2.0.0"
                // 可执行文件版本信息（jpackage 写入 exe 资源，使用 ASCII 以避免资源编码问题；中文说明见 README）
                description = "Offline Table Converter - offline screenshot to Excel"
                vendor = "OITX"
                windows {
                    upgradeUuid = "6f1c2b7e-3d4a-4c5b-8e9f-0a1b2c3d4e5f"
                    menuGroup = "OITX"
                    menu = true
                    shortcut = true
                    perUserInstall = true
                }
            }
        }
    }
}

dependencies {
    implementation(project(":shared"))

    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.compose.material3:material3:1.13.0") // Apache-2.0

    // OCR（Apache-2.0）；传递依赖 org.openpnp:opencv（Apache-2.0，含 Windows x86_64 原生库）与 slf4j-api
    implementation("io.github.hzkitty:rapidocr4j:1.0.3")
    // 桌面端 ONNX Runtime（MIT）：RapidOCR4j 要求 1.18.x；与 Android 端 onnxruntime-android 按 source set 隔离
    implementation("com.microsoft.onnxruntime:onnxruntime:1.18.0")
    implementation("org.slf4j:slf4j-nop:2.0.7") // 无日志后端：应用不写任何日志文件
    // org.json：与 Android 平台同源的 Apache-2.0 实现（JSON License 的 org.json:json 不满足 MIT/Apache-2.0 许可白名单）
    implementation("com.vaadin.external.google:android-json:0.0.20131108.vaadin1") // Apache-2.0

    testImplementation("junit:junit:4.13.2")
}

sourceSets {
    getByName("main") {
        // 表格结构模型与许可说明作为应用资源打进 jar（单一来源：仓库根 models/table 与 licenses/）
        resources.srcDir(File(rootProject.projectDir.parentFile, "models/table"))
        resources.srcDir(File(rootProject.projectDir.parentFile, "licenses"))
    }
}

tasks.withType<Test>().configureEach {
    useJUnit()
    testLogging {
        events("passed", "failed", "skipped")
    }
}
