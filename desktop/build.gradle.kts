// 顶层构建脚本：仅声明插件版本（Compose Multiplatform 1.13.0 / Kotlin 2.4.20 / JDK 17）。
// Android 工程仍使用 Kotlin 1.9.24 编译同一份 shared/ 源码；shared/ 必须同时兼容两套编译器。
plugins {
    kotlin("jvm") version "2.4.20" apply false
    id("org.jetbrains.compose") version "1.13.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20" apply false
}
