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
    implementation(libs.serialization.json)
    testImplementation(libs.junit)
}

tasks.test {
    // 可选：-PscoreDir=<目录>，用本机真实曲谱做导入测试（只读）
    providers.gradleProperty("scoreDir").orNull?.let { systemProperty("scoreDir", it) }
    // 可选：-PxmlOut=<目录>，把转换后的 MusicXML 写出来检查排版
    providers.gradleProperty("xmlOut").orNull?.let { systemProperty("xmlOut", it) }
    // 可选：-Ptune=<秒>，搜索指法权重
    providers.gradleProperty("tune").orNull?.let { systemProperty("tune", it) }
    providers.gradleProperty("variants").orNull?.let { systemProperty("variants", it) }
    testLogging { events("failed"); showStandardStreams = true }
}
