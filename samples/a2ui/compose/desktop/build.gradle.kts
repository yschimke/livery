// The A2UI sample on the desktop: `./gradlew :samples-a2ui-desktop:run`. Never published.
plugins {
  alias(libs.plugins.kotlin.jvm)
  alias(libs.plugins.compose.multiplatform)
  alias(libs.plugins.compose.compiler)
}

// The A2UI port is Java 21 bytecode.
kotlin { jvmToolchain(21) }

// The app itself, compiled here against the A2UI port and in ../android against AndroidX's own library.
sourceSets.main { kotlin.srcDir("../shared/kotlin") }

tasks.processResources { from("../../messages.json") }

dependencies {
  implementation(project(":livery-a2ui-compose"))
  implementation(libs.a2ui.cmp.material3)
  implementation(libs.a2ui.cmp.material3.base)
  implementation(libs.kotlinx.serialization.json)
  implementation(compose.desktop.currentOs)
}

compose.desktop {
  application {
    mainClass = "ee.schimke.livery.samples.a2ui.MainKt"
    // `run` would otherwise use the JVM Gradle itself runs on, which may be older than 21.
    javaHome = javaToolchains.launcherFor(java.toolchain).get().metadata.installationPath.asFile.path
  }
}
