plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.swc.memoryanchor.data"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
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

ksp {
    // 导出每版 schema JSON 供 CI diff 检验（§4 迁移铁律 P2-4）
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
}

configurations.all {
    resolutionStrategy {
        // 对齐 contract/cloud 叶片的既定解法：kotlinx-serialization 1.12.0 与 2026 年线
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

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.datastore.preferences)
    implementation(libs.work.runtime)
    implementation(libs.exifinterface)
    implementation(libs.kotlinx.coroutines.android)
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")

    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.robolectric)
}

tasks.withType<Test>().configureEach {
    useJUnit()
}
