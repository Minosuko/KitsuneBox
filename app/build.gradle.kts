import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// FoxySec 签名配置从 local.properties 读取（已被 .gitignore 忽略，凭据不进仓库）。
val foxysecProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val foxysecStoreFile = foxysecProps.getProperty("foxysec.storeFile")?.let { file(it) }
val foxysecUsable = foxysecStoreFile != null && foxysecStoreFile.exists()

android {
    namespace = "com.minosuko.kitsunebox"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.minosuko.kitsunebox"
        minSdk = 29
        targetSdk = 36
        versionCode = 21
        versionName = "3.7.1"
    }

    signingConfigs {
        if (foxysecUsable) {
            create("foxysec") {
                storeFile = foxysecStoreFile
                storeType = "PKCS12"
                storePassword = foxysecProps.getProperty("foxysec.storePassword")
                keyAlias = foxysecProps.getProperty("foxysec.keyAlias")
                keyPassword = foxysecProps.getProperty("foxysec.keyPassword")
                // v2 兜底 + v3 支持后续轮换密钥；minSdk 29 的设备全部支持。
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            // 和 mochi 官方 demo 一样发优化包：debug 包是解释执行 + 无 R8，启动和滚动都会明显更慢。
            isMinifyEnabled = true
            // 图标资源按名字动态读取，别裁资源。
            isShrinkResources = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // 有 FoxySec keystore 就用它签 release，否则退回 debug 签名方便直接安装。
            signingConfig = if (foxysecUsable) {
                signingConfigs.getByName("foxysec")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets["main"].assets.srcDir(rootProject.file("modules"))

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
    }

    lint {
        // 依赖版本是刻意固定的：版本检查 lint 只会报告"有更新"，而且 backdrop 2.x / materialkolor 6.x
        // 这类跨大版本升级会破坏 API；升级由人工逐个评估，不让 lint 联网检查（也保证构建可离线）。
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
        // mochi 库的风格检查对应的是刻意保留的设计：行副标题用「·」拼接信息、操作按钮占满整行宽度、
        // 首页/设置的信息卡片密度，都是当前 UI 的既定样式，不是问题。
        disable += setOf("MochiDotJoinedText", "MochiFullWidthButton", "MochiTooManyCards")
        // minSdk 29 起自适应图标（mipmap-anydpi）始终生效，mipmap-*dpi 里的 PNG 只是兜底，
        // 不会被用作圆形图标，圆角形状检查不适用。
        disable += setOf("IconLauncherShape")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Windows + paths containing non-ASCII characters: the test worker otherwise uses the system
// encoding (GBK) to parse the classpath, corrupting directory names and throwing
// ClassNotFoundException; force UTF-8 for the worker.
tasks.withType<Test>().configureEach {
    jvmArgs("-Dfile.encoding=UTF-8")
    systemProperty("file.encoding", "UTF-8")
}

dependencies {
    val composeVersion = "1.10.6"
    implementation("androidx.compose.ui:ui:$composeVersion")
    implementation("androidx.compose.ui:ui-graphics:$composeVersion")
    implementation("androidx.compose.foundation:foundation:$composeVersion")
    implementation("androidx.compose.runtime:runtime:$composeVersion")
    implementation("androidx.activity:activity-compose:1.12.4")
implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-collections-immutable:0.5.2")

    // Liquid glass engine (GPU backdrop sampling + refraction shaders)
    implementation("io.github.kyant0:backdrop:1.0.6")
    implementation("io.github.kyant0:capsule:2.1.3")
    // Material You color science (HCT tonal schemes)
    implementation("com.materialkolor:material-color-utilities:4.1.1")

    // mochi-compose component library (iOS-style Compose theme + components)
    val mochiVersion = "0.6.6"
    implementation("io.github.feice11:mochi-compose:$mochiVersion")
    implementation("io.github.feice11:mochi-icons:$mochiVersion")
    implementation("io.github.feice11:mochi-ios:$mochiVersion")
    implementation("io.github.feice11:mochi-nothing:$mochiVersion")

    // Network image loading for module thumbnails (magiskmodule.com /api/modules `thumbnail` field)
    implementation("io.coil-kt.coil3:coil-compose:3.2.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.2.0")

    // WebViewAssetLoader: serves a rooted module's webroot as its WebUI (APatch / KernelSU style)
    implementation("androidx.webkit:webkit:1.12.1")

    // Pure-JVM unit tests (app/src/test, JUnit 4). Run: ./gradlew :app:testDebugUnitTest
    testImplementation("junit:junit:4.13.2")
}
