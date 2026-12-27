plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

dependencies {
    api(project(":memory-anchor:contract"))
    api(project(":memory-anchor:core"))

    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.core)
    // kotlinx-serialization 1.12.0 依赖 Kotlin 2.4 元数据，与本工程 Kotlin 2.2.21 编译器不兼容；
    // 模块内强制回退到面向 Kotlin 2.2 编译的 1.11.0（不动全局 catalog，避免影响他叶模块）。
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")

    testImplementation(libs.junit4)
    testImplementation(libs.okhttp.mockwebserver)
}

tasks.withType<Test>().configureEach {
    useJUnit()
}

configurations.all {
    resolutionStrategy {
        force("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
        force("org.jetbrains.kotlinx:kotlinx-serialization-json-jvm:1.11.0")
        force("org.jetbrains.kotlinx:kotlinx-serialization-core:1.11.0")
        force("org.jetbrains.kotlinx:kotlinx-serialization-core-jvm:1.11.0")
        force("org.jetbrains.kotlin:kotlin-stdlib:2.2.21")
    }
}
