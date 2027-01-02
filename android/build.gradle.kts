// 顶层构建脚本：仅声明插件版本（与 CI 一致：JDK 17 / Gradle 8.7 / AGP 8.5.2 / Kotlin 1.9.24）
plugins {
    id("com.android.application") version "8.5.2" apply false
    id("org.jetbrains.kotlin.android") version "1.9.24" apply false
    id("org.jetbrains.kotlin.jvm") version "1.9.24" apply false
    id("org.jetbrains.kotlin.plugin.parcelize") version "1.9.24" apply false
}
