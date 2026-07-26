rootProject.name = "front"
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

pluginManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
    }
}

include(":composeApp")
// shared 模块（com.eduapp，MVI 重构半成品）当前未被 composeApp / iosApp 引用（grep 引用数为 0），
// 且无测试、含未完成的时钟桩，暂从主构建摘出以免每次编译 4 个目标拖慢构建。
// 恢复迁移时取消本行注释，并同步恢复 composeApp/build.gradle.kts 的 implementation(projects.shared)。
// include(":shared")
