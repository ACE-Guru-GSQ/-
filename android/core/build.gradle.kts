// 纯 JVM Kotlin 模块：HarmonyOS core/** 算法的 Kotlin 移植（表格结构、编辑、XLSX、历史编解码、图像算法、识别决策）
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
}

tasks.withType<Test>().configureEach {
    useJUnit()
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = false
    }
    // 端到端测试写出 XLSX 样本，供 scripts/verify_xlsx.py 独立交叉验证
    systemProperty("oitx.xlsxOutDir", layout.buildDirectory.dir("xlsx-samples").get().asFile.absolutePath)
}
