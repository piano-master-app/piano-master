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
    // 可选：-PscoreDir=<目录>，用本机真实曲谱做导入测试（只读）
    providers.gradleProperty("scoreDir").orNull?.let { systemProperty("scoreDir", it) }
    providers.gradleProperty("courseFile").orNull?.let { systemProperty("courseFile", it); inputs.file(it) }
    // 可选：-PxmlOut=<目录>，把转换后的 MusicXML 写出来检查排版
    providers.gradleProperty("xmlOut").orNull?.let { systemProperty("xmlOut", it) }
    // 可选：-Ptune=<秒>，搜索指法权重
    providers.gradleProperty("tune").orNull?.let { systemProperty("tune", it) }
    providers.gradleProperty("variants").orNull?.let { systemProperty("variants", it) }
    // 可选：-PexportDesktop=<桌面端仓库路径>，导出课程、内置曲目和两端核对用的数据，见 DesktopExportTest
    providers.gradleProperty("exportDesktop").orNull?.let { systemProperty("exportDesktop", it) }
    testLogging { events("failed"); showStandardStreams = true }
}
