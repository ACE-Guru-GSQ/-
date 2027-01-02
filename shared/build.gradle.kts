// 纯 JVM Kotlin 模块：HarmonyOS core/** 算法的 Kotlin 移植（表格结构、编辑、XLSX、历史编解码、图像算法、识别决策）
// + RapidTable 表格结构识别（SLANet @ onnxruntime，复用 RapidAI/RapidTable 模型与算法，Apache-2.0）
plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    // org.json 由 Android 平台提供；JVM 单元测试使用 Maven Central 的同构实现
    compileOnly("org.json:json:20240303")
    testImplementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")

    // onnxruntime 仅编译期依赖其 Java API；运行时由 app 提供 onnxruntime-android，
    // JVM 单元测试使用桌面版（自带 Linux x86_64 原生库）执行真实模型推理
    compileOnly("com.microsoft.onnxruntime:onnxruntime:1.13.1")
    testImplementation("com.microsoft.onnxruntime:onnxruntime:1.13.1")
}

tasks.withType<Test>().configureEach {
    useJUnit()
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = false
    }
    // 端到端测试写出 XLSX 样本，供 scripts/verify_xlsx.py 独立交叉验证
    systemProperty("oitx.xlsxOutDir", layout.buildDirectory.dir("xlsx-samples").get().asFile.absolutePath)
    // RapidTable 真实模型推理测试：模型位于仓库根 models/table（CI 与本地一致）
    systemProperty("oitx.slanetModel", File(rootProject.projectDir.parentFile, "models/table/ch_ppstructure_mobile_v2_SLANet.onnx").absolutePath)
    // 券商成交 golden 集（TS 与 Kotlin 共用同一批夹具）：Android 与桌面工程的 rootProject 都位于仓库子目录，故取其上级
    systemProperty("oitx.goldenDir", File(rootProject.projectDir.parentFile, "tests/golden/broker_trades").absolutePath)
}
