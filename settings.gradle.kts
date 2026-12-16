pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "ElderLauncher"
include(":app")

// 腾讯云 TUICallKit（源码 module 集成，官方主推方式：内部版本自动对齐）
include(":tuicallkit-kt")
include(":atomic_x")
