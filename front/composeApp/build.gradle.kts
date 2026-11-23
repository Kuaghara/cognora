import com.android.build.api.variant.HasUnitTestBuilder
import com.codingfeline.buildkonfig.compiler.FieldSpec.Type.STRING
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.buildkonfig)
}

kotlin {
    compilerOptions {
        // 在多平台声明与实现机制完全稳定前，先关闭相关试验警告，减少构建噪声。
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    listOf(
        iosArm64(),
        iosSimulatorArm64()
    ).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "ComposeApp"
            isStatic = true
        }
    }

    sourceSets {
        androidMain.dependencies {
            implementation(libs.androidx.core.ktx)
            implementation(libs.androidx.security.crypto)
            implementation(libs.androidx.activity.compose)
            implementation(libs.compose.uiToolingPreview)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.mlkit.text.recognition.chinese)
            implementation(libs.kotlinx.coroutines.play.services)
            implementation(libs.vosk.android)
        }

        commonMain.dependencies {
            // 见 settings.gradle.kts：shared 为未接入的重构半成品，暂不参与构建。
            // implementation(projects.shared)
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.ui)
            implementation(libs.compose.ui.backhandler)
            implementation(libs.compose.components.resources)
            implementation(libs.compose.uiToolingPreview)
            implementation(libs.androidx.lifecycle.viewmodelCompose)
            implementation(libs.androidx.lifecycle.runtimeCompose)
            implementation(libs.androidx.navigation.compose)
            implementation(libs.androidx.datastore.preferences)
            implementation(libs.koin.compose)
            implementation(libs.koin.compose.viewmodel)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.datetime)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.logging)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
        }

        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }

        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.ktor.client.mock)
        }
    }
}

android {
    namespace = "org.example.front"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "org.example.front"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "1.0"

        val backendBaseUrl = (project.findProperty("backendBaseUrl") as String?) ?: "http://10.0.2.2:18080"

        buildConfigField("String", "BACKEND_BASE_URL", "\"$backendBaseUrl\"")
    }

    buildFeatures {
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            val releaseBackendUrl = (
                project.findProperty("releaseBackendBaseUrl") as String?
                    ?: project.findProperty("backendBaseUrl") as String?
                )?.trim()
            buildConfigField(
                "String",
                "BACKEND_BASE_URL",
                "\"${releaseBackendUrl ?: "https://invalid.invalid"}\""
            )
            tasks.configureEach {
                if (name.contains("Release") && name.startsWith("assemble")) {
                    doFirst {
                        if (releaseBackendUrl == null || !releaseBackendUrl.startsWith("https://")) {
                            throw GradleException(
                                "release builds require -PreleaseBackendBaseUrl=https://..."
                            )
                        }
                    }
                }
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    // AGP 9 会为 Compose 模块自动注册 generate<BuildType>ComposePreview 任务，
    // 该任务在 configure 阶段断言单元测试必须能访问已编译的 Android 资源，
    // 否则整个 build 在 sync 阶段就失败（报 "Compose Preview failed ... in finalizeDsl"）。
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

// 同一套 Compose Preview 任务对 release 变体也要求存在单元测试组件
// （否则报 "Unit tests are disabled for this variant (enableUnitTest = false)"），
// 因此为 release 显式开启单元测试，才能让 sync / tasks 正常完成。
// 注：VariantBuilder 上的 enableUnitTest 已被 Kotlin 隐藏弃用，须经 HasUnitTestBuilder 访问。
androidComponents {
    beforeVariants(selector().withBuildType("release")) { variant ->
        (variant as? HasUnitTestBuilder)?.apply { enableUnitTest = true }
    }
}

dependencies {
    debugImplementation(libs.compose.uiTooling)
}

// KMP 版 BuildConfig：生成的 org.example.front.BuildKonfig 在 Android / iOS 两侧都可用，
// 与 AGP 的 BuildConfig（仅 Android）取值同源，均来自 front/gradle.properties。
// 目前仅完成生成配置，业务代码仍走 PlatformSecrets 的 expect/actual，尚未切换。
buildkonfig {
    packageName.set("org.example.front")

    defaultConfigs {
        val backendBaseUrl = (project.findProperty("backendBaseUrl") as String?)
            ?: "http://10.0.2.2:18080"

        buildConfigField(STRING, "BACKEND_BASE_URL", backendBaseUrl)
    }
}

