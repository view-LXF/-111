plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The jury build must never inherit debug-only instrumentation, launchers, or audio fixtures.
// Keeping -PexperimentAssets separate preserves the opt-in, isolated experiment package.
val national = providers.gradleProperty("nationalInstall").orNull == "true"
val research = providers.gradleProperty("experimentAssets").orNull == "true"
val demoOnly = national && !research

android {
    namespace = "com.echoguard.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.echoguard.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 13
        versionName = "2.6.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    // Separate install and launcher name for paired field trials.
    val paired = providers.gradleProperty("competitionInstall").orNull == "true"
    require(!(national && paired)) { "Choose only one of nationalInstall and competitionInstall" }
    // Explicitly opt in to local research audio. Never add it to a normal APK.
    when {
        research -> sourceSets["debug"].res.srcDir("src/experiment/res")
        demoOnly -> sourceSets["debug"].setRoot("src/national")
        paired -> sourceSets["debug"].res.srcDir("src/competition/res")
    }
    if (research) {
        val assets = layout.buildDirectory.dir("queue-evaluation").get().asFile
        require(assets.resolve("regression").isDirectory) { "Run scripts/queue_eval/android_assets.py first" }
        sourceSets["debug"].assets.srcDir(assets)
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("debug")
        }
        debug {
            applicationIdSuffix = when {
                research -> ".experiment"
                national -> ".national"
                paired -> ".competition"
                else -> ".pixel"
            }
            if (research) versionNameSuffix = "-local-evaluation"
            else if (national) versionNameSuffix = "-national"
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    sourceSets["main"].java.srcDir(rootProject.file("shared/src/main/kotlin"))
    sourceSets["test"].resources.srcDir(rootProject.file("shared/testdata"))

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = true
        }
    }

    androidResources {
        // 仅对需内存映射的 TFLite 及测试 WAV 保留非压缩，允许 Vosk 与 Dolphin 离线模型通过标准 Deflate 压缩大幅减包
        noCompress += listOf("tflite", "wav")
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            pickFirsts += listOf("**/*.so")
        }
        resources {
            excludes += listOf("/META-INF/{AL2.0,LGPL2.1}")
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // 端侧离线流式中文语音识别引擎（Vosk + 原生 JNA AAR 以确保打包 libjnidispatch.so）
    implementation("com.alphacephei:vosk-android:0.3.47")
    implementation("net.java.dev.jna:jna:5.13.0@aar")
    // 离线方言辅助解码器；模型和运行库均随安装包提供。
    implementation(files("libs/sherpa-onnx-2.0.2.aar"))

    // 端侧离线危险音分类引擎（YAMNet TensorFlow Lite）
    implementation("org.tensorflow:tensorflow-lite:2.14.0")

    // 端侧离线中文票据 OCR 识别（Bundled 离线模型，断网可用）
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    implementation("androidx.exifinterface:exifinterface:1.4.1")

    // 汉字转拼音库，用于口语谐音归一化与模糊匹配
    implementation("com.belerweb:pinyin4j:2.5.1")

    testImplementation("junit:junit:4.13.2")
    if (!demoOnly) {
        debugImplementation("androidx.compose.ui:ui-tooling")
        debugImplementation("androidx.compose.ui:ui-test-manifest")
    }
}
