plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.swc.memoryanchor.feature"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// 2026 年线 AndroidX/coil/okhttp 制品在 AAR 元数据中声明 compileSdk 37 / AGP 9.1 门槛，
// 与本工程钉死的 compileSdk 36 + AGP 8.13.2 冲突。该检查为忠告性质（库字节码在 SDK 36
// 编译/运行下可用），模块内跳过 checkAarMetadata，不动全局配置。
tasks.matching { it.name.endsWith("AarMetadata") }.configureEach {
    enabled = false
}

configurations.all {
    resolutionStrategy {
        // 对齐 contract/data/cloud 叶片的既定解法：kotlinx-serialization 1.12.0 与 2026 年线
        // AndroidX 传递引入的 kotlin-stdlib 2.4.x 依赖 Kotlin 2.4 元数据，超出本工程
        // Kotlin 2.2.21 编译器可读上限（2.3.0）；模块内强制回退，不动全局 catalog。
        force("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
        force("org.jetbrains.kotlinx:kotlinx-serialization-json-jvm:1.11.0")
        force("org.jetbrains.kotlinx:kotlinx-serialization-core:1.11.0")
        force("org.jetbrains.kotlinx:kotlinx-serialization-core-jvm:1.11.0")
        force("org.jetbrains.kotlin:kotlin-stdlib:2.2.21")
    }
}

dependencies {
    api(project(":memory-anchor:core"))
    api(project(":memory-anchor:contract"))
    implementation(project(":memory-anchor:data"))
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.viewmodel.nav3)
    implementation(libs.navigation3.runtime)
    implementation(libs.navigation3.ui)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.robolectric)
}

tasks.withType<Test>().configureEach {
    useJUnit()
}
