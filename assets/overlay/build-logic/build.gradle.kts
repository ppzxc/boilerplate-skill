plugins {
    `kotlin-dsl`
}

repositories {
    gradlePluginPortal()
    mavenCentral()
}

dependencies {
    implementation("net.ltgt.gradle:gradle-errorprone-plugin:${libs.versions.errorprone.plugin.get()}")
    implementation("com.diffplug.spotless:spotless-plugin-gradle:${libs.versions.spotless.get()}")
    implementation("info.solidsoft.gradle.pitest:gradle-pitest-plugin:${libs.versions.pitest.plugin.get()}")
    implementation("org.cyclonedx:cyclonedx-gradle-plugin:${libs.versions.cyclonedx.plugin.get()}")
}
