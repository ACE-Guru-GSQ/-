// 仓库说明：Google Maven 使用其规范后端 dl.google.com/dl/android/maven2（与 maven.google.com 同源），
// 便于在受限网络与 GitHub Actions 上使用同一配置。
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
include(":app")
