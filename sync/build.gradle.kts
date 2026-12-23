plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    api(libs.serialization.json)
    testImplementation(libs.junit)
}

tasks.test {
    // 可选：-PsyncPort=<端口>，与正在运行的 Mac 端自检服务对接（见 InteropTest）
    providers.gradleProperty("syncPort").orNull?.let { systemProperty("syncPort", it) }
    providers.gradleProperty("syncPhoto").orNull?.let { systemProperty("syncPhoto", it) }
    // 可选：-PwriteVectors，重新生成 docs/sync-vectors
    if (providers.gradleProperty("writeVectors").isPresent) systemProperty("writeVectors", "true")
    systemProperty("vectors", rootProject.file("docs/sync-vectors").path)
    testLogging { events("failed"); showStandardStreams = true }
}
