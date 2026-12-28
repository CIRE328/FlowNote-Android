import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

/**
 * 发布签名：全部来自本地 gradle.properties（~/.gradle/gradle.properties 或项目 local.properties）或环境变量，
 * 仓库内不保存任何密钥。未配置时 release 仍可构建（未签名），但不会影响调试构建。
 */
val releaseStoreFile: String? = (findProperty("flownote.storeFile") as String?)?.takeIf { it.isNotBlank() }
    ?: System.getenv("FLONOTE_STORE_FILE")
val releaseStorePassword: String? = (findProperty("flownote.storePassword") as String?)?.takeIf { it.isNotBlank() }
    ?: System.getenv("FLONOTE_STORE_PASSWORD")
val releaseKeyAlias: String? = (findProperty("flownote.keyAlias") as String?)?.takeIf { it.isNotBlank() }
    ?: System.getenv("FLONOTE_KEY_ALIAS")
val releaseKeyPassword: String? = (findProperty("flownote.keyPassword") as String?)?.takeIf { it.isNotBlank() }
    ?: System.getenv("FLONOTE_KEY_PASSWORD")
val hasReleaseSigning = listOf(releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
    .all { !it.isNullOrBlank() }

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
        // androidTest（Room / 接力契约测试）需要显式指定 runner。
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // 注意：不要在这里再配 ndk.abiFilters —— AGP 不允许它与下方 splits.abi.include 同时出现
        // （Conflicting configuration ... cannot be present when splits abi filters are set）。
        // 32 位 .so 的排除见 packaging.jniLibs.excludes。
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            // 调试包不做混淆与资源压缩；FlowLog 依据 BuildConfig.DEBUG 决定是否写 logcat。
            isMinifyEnabled = false
            isShrinkResources = false
        }
        release {
            // 发布包开启 R8 代码压缩与资源压缩，规则见 app/proguard-rules.pro
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_25
        targetCompatibility = JavaVersion.VERSION_25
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

    splits {
        abi {
            // minSdk 31 的真机几乎都是 arm64，x86_64 仅保留给模拟器调试；
            // 按 ABI 拆分可去掉 armeabi-v7a / x86 两份冗余 .so（ML Kit OCR 库体积最大）。
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }

    packaging {
        // 全面 64 位：在合并 / 打包阶段就剔除 32 位原生库（依赖如 ML Kit bundled OCR 默认带四个 ABI），
        // 只保留 arm64-v8a（真机）与 x86_64（模拟器调试），与下方 splits.abi.include 保持一致。
        jniLibs {
            excludes += setOf("lib/armeabi-v7a/**", "lib/x86/**")
        }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/DEPENDENCIES",
                // PDFBox 传递引入的 BouncyCastle 后量子密码参数表（约 8 MB），PDF 文字层解析用不到。
                "org/bouncycastle/pqc/**"
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    sourceSets {
        // srcDirs(...) 在 AGP 9.5 已弃用，改用 directories 可变集合（元素为路径字符串）。
        getByName("main") {
            kotlin.directories += "src/main/kotlin"
        }
        getByName("test") {
            kotlin.directories += "src/test/kotlin"
        }
        getByName("androidTest") {
            kotlin.directories += "src/androidTest/kotlin"
            // MigrationTestHelper 从 assets 读取导出的 Room schema（<数据库全限定名>/<version>.json）
            assets.directories += "$projectDir/schemas"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_25)
    }
}

ksp {
    // 导出 Room schema：每次版本升级都会生成一份 JSON，需随代码提交，
    // 用于校验迁移（MigrationTestHelper）与将来使用 @AutoMigration。
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    // Material Color Utilities（HCT 色调板 / 动态配色算法，用于自定义种子色生成 M3 ColorScheme）
    implementation(libs.google.material)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    // 应用内语言切换：AppCompatDelegate.setApplicationLocales
    implementation(libs.androidx.appcompat)
    implementation(libs.kotlinx.coroutines.android)

    // 键值设置：Preferences DataStore（替代 SharedPreferences）
    implementation(libs.androidx.datastore.preferences)

    // JSON：kotlinx.serialization（替代 org.json 手写序列化）
    implementation(libs.kotlinx.serialization.json)

    // 结构化本地存储：Room（会话/笔记、确认库、资料库、目标计划、复习卡片按行读写，避免全量 JSON 重写）
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // 敏感凭据：Tink + Android Keystore（security-crypto 已弃用）
    implementation(libs.tink.android)

    // 端侧 OCR（Google ML Kit 离线文字识别，中文 + 拉丁）
    implementation(libs.mlkit.text.recognition.chinese)

    // 拍照通过系统相机 ACTION_IMAGE_CAPTURE + FileProvider 完成，无需 CameraX 依赖

    // PDF 文字层解析（Apache PDFBox Android 移植版）
    implementation(libs.pdfbox.android)

    testImplementation(libs.junit)
    debugImplementation(libs.compose.ui.tooling)
    // Compose UI 测试需要 debug 清单里的测试 Activity（createComposeRule 宿主）
    debugImplementation(libs.compose.ui.test.manifest)

    // 仪器测试：真实 Room DAO 契约、事务回滚、接力验签契约（app/src/androidTest）。
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    // 较新的 Espresso：旧版 3.5.0 在 Android 17 上会调已被移除的 InputManager.getInstance 导致 onIdle 崩溃
    androidTestImplementation(libs.androidx.test.espresso.core)
    // Room 迁移测试（MigrationTestHelper，1 → 2）
    androidTestImplementation(libs.androidx.room.testing)
}
