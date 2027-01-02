// Windows 桌面工程（v2.0）：Compose Multiplatform Desktop / JVM，完全离线。
// 模块布局：Kotlin 核心算法位于仓库根 shared/（纯 JVM 模块，Android 与 Windows 桌面共用，
// 不为任何一端单独复制一份核心算法）；本工程以 :shared 名称引入该目录，:app 为桌面应用层。
// 仓库：Compose 插件来自 Gradle 插件门户；androidx.compose.* 运行时来自 Google Maven；其余来自 Maven Central。
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        google()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
        google()
    }
}
rootProject.name = "OfflineTableConverterDesktop"
include(":shared")
project(":shared").projectDir = file("../shared")
include(":app")
