// 仓库说明：Google Maven 使用其规范后端 dl.google.com/dl/android/maven2（与 maven.google.com 同源），
// 便于在受限网络与 GitHub Actions 上使用同一配置。
//
// 模块布局（v2.0）：Kotlin 核心算法位于仓库根 shared/（纯 JVM 模块，Android 与 Windows 桌面共用，
// 不为任何一端单独复制一份核心算法）；本工程以 :core 名称引入该目录。
pluginManagement {
    repositories {
        maven { url = uri("https://dl.google.com/dl/android/maven2") }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven { url = uri("https://dl.google.com/dl/android/maven2") }
        mavenCentral()
    }
}
rootProject.name = "OfflineTableConverter"
include(":core")
project(":core").projectDir = file("../shared")
include(":app")
