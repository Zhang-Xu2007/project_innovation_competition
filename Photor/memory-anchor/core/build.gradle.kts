plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

dependencies {
    api(project(":memory-anchor:contract"))

    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit4)
}

tasks.withType<Test>().configureEach {
    useJUnit()
}
