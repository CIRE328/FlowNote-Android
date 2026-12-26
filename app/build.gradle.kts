import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.flownote.learning"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.flownote.learning"
        minSdk = 31
        targetSdk = 37
        versionCode = 1008000
        versionName = "1.8.0"
        vectorDrawables { useSupportLibrary = true }
    }

    buildTypes {
        release {
            // 发布包开启 R8 代码压缩与资源压缩，规则见 app/proguard-rules.pro
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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

    lint {
        // 中英双语资源：缺译与死键按错误处理，避免两份 strings.xml 漂移。
        error += setOf("MissingTranslation", "UnusedResources")
    }

    bundle {
        language {
            // 应用内切换语言，不能按语言拆分，否则 values-en 可能不在安装包内。
            enableSplit = false
        }
    }

    packaging {
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES")
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    sourceSets {
        getByName("main") {
            kotlin.srcDirs("src/main/kotlin")
        }
        getByName("test") {
            kotlin.srcDirs("src/test/kotlin")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.08.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3:1.5.0")
    // Material Color Utilities（HCT 色调板 / 动态配色算法，用于自定义种子色生成 M3 ColorScheme）
    implementation("com.google.android.material:material:1.14.0")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    // 应用内语言切换：AppCompatDelegate.setApplicationLocales
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // 键值设置：Preferences DataStore（替代 SharedPreferences）
    implementation("androidx.datastore:datastore-preferences:1.3.0")

    // JSON：kotlinx.serialization（替代 org.json 手写序列化）
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")

    // 结构化本地存储：Room（会话/笔记、确认库、资料库、目标计划、复习卡片按行读写，避免全量 JSON 重写）
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    // 敏感凭据：Tink + Android Keystore（security-crypto 已弃用）
    implementation("com.google.crypto.tink:tink-android:1.24.0")

    // 端侧 OCR（Google ML Kit 离线文字识别，中文 + 拉丁）
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")

    // 拍照通过系统相机 ACTION_IMAGE_CAPTURE + FileProvider 完成，无需 CameraX 依赖

    // PDF 文字层解析（Apache PDFBox Android 移植版）
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    testImplementation("junit:junit:4.13.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
