plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization") version "2.0.21"
    id("com.google.devtools.ksp")
}

android {
    namespace = "app.quandian"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.quandian"
        minSdk = 26
        targetSdk = 36
        versionCode = 31
        versionName = "1.5.1"
        manifestPlaceholders["quandianLabel"] = "@string/app_name"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
    }

    flavorDimensions += "channel"
    productFlavors {
        create("formats") {
            dimension = "channel"
            applicationIdSuffix = ".formats"
            // 产品显示名只有一处来源：@string/app_name。
            // 这里不再覆盖，否则并行安装的那一份会叫另一个名字。
        }
        create("production") {
            dimension = "channel"
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
        )
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        // 界面现在从 @string/app_name 取产品名（书架标题、BrandSign 无障碍语义），
        // 离线渲染用例必须能解析字符串资源，否则 stringResource 直接抛
        // Resources$NotFoundException。滑块手势用例本来就在独立任务里跑，
        // 打开资源不会把它们和其余用例塞回同一个 JVM。
        unitTests.isIncludeAndroidResources = true
        // 不开 isIncludeAndroidResources：宿主 Activity 由 SliderInteractionTest 的
        // SliderTestApplication 用 ShadowPackageManager 自行注册，不依赖全局清单。
        // 打开它反而会在全量套件里拖慢 Robolectric 的资源加载。
    }
}

/**
 * Compose 驱动的滑块手势用例与普通 JVM 套件分开跑。
 *
 * 这四条用例单独执行全部通过，但与其他 Robolectric 用例同进程时，
 * Compose 的 idling registry 会被前面的用例污染，报「did not get idle」。
 * 这是 Robolectric + Compose 的夹具限制，不是产品缺陷——同一份源码单跑就过。
 *
 * 因此：
 *  - `testDebugUnitTest`（默认）排除这四条，保证常规套件稳定全绿。
 *  - `sliderGestureTest` 单独跑这四条，作为可重复的定向证据。
 *  - 真实手势的最终判据是 Android 模拟器 与真机验收。
 */
val sliderGestureClasses = listOf(
    "app.quandian.SliderInteractionTest",
)

tasks.register<Test>("sliderGestureTest") {
    group = "verification"
    description = "Compose 滑块语义与手势（独立进程，避免 idling 污染）"
    val debugUnitTest = tasks.named<Test>("testFormatsDebugUnitTest")
    dependsOn(debugUnitTest.map { it.dependsOn })
    testClassesDirs = debugUnitTest.get().testClassesDirs
    classpath = debugUnitTest.get().classpath
    include("**/SliderInteractionTest.class")
    systemProperties = debugUnitTest.get().systemProperties
    jvmArgs = debugUnitTest.get().jvmArgs
    // 独占一个 JVM，不与其它 Robolectric 用例共享 idling 状态
    forkEvery = 1
    maxParallelForks = 1
}

// Compose's idle registry can carry state between separate Robolectric hosts.
tasks.register<Test>("readerEditorTest") {
    group = "verification"
    description = "Run the reader note editor interaction tests in an isolated process"
    val formatsUnitTest = tasks.named<Test>("testFormatsDebugUnitTest")
    dependsOn(formatsUnitTest.map { it.dependsOn })
    testClassesDirs = formatsUnitTest.get().testClassesDirs
    classpath = formatsUnitTest.get().classpath
    include("**/ReaderEditorSemanticsTest.class")
    systemProperties = formatsUnitTest.get().systemProperties
    jvmArgs = formatsUnitTest.get().jvmArgs
    maxParallelForks = 1
    forkEvery = 1
}

tasks.withType<Test>().configureEach {
    if (name.endsWith("UnitTest")) {
        filter {
            sliderGestureClasses.forEach { excludeTestsMatching(it) }
            excludeTestsMatching("app.quandian.ReaderEditorSemanticsTest")
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
}

dependencies {
    implementation(project(":core"))

    // Compose
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Activity / Lifecycle
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")

    // Navigation
    implementation("androidx.navigation:navigation-compose:2.8.5")

    // Room
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // DataStore
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // WebView 支持
    implementation("androidx.webkit:webkit:1.12.1")

    // 文档导入
    implementation("androidx.documentfile:documentfile:1.0.1")

    // JSON（Block 列表落库）
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    // 测试
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.room:room-testing:2.6.1")
    // Compose 在 JVM 上渲染（Robolectric NATIVE 图形）——无设备环境的视觉验收
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    // Robolectric 下 createComposeRule 要一个已声明的 ComponentActivity
    testImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("androidx.arch.core:core-testing:2.2.0")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
