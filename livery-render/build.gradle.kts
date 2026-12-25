plugins {
  alias(libs.plugins.kotlin.multiplatform)
  alias(libs.plugins.testballoon)
  alias(libs.plugins.compose.multiplatform)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

// Headless renders of templates to PNG on the JVM, through rc-players' Compose player on Skia:
// what an agent, a CI preview step or a picker's preview generator looks at.
kotlin {
  jvmToolchain(17)
  jvm()
  sourceSets {
    jvmMain.dependencies {
      api(project(":livery-compose"))
      // A catalog source tree's files (sidecars, fonts.json), for CatalogPreviews.
      implementation(project(":livery-catalog"))
      // Material 3's baseline schemes as theme roles, for the previews' light and dark modes.
      implementation(project(":livery-compose-material3"))
      // A Wear widget host's containers (`RcWearHost`), to draw a Wear widget in each of them.
      implementation(project.dependencies.platform(libs.rc.players.bom))
      implementation(libs.rc.widget.core)
      // Platform-neutral: Skia's natives for every desktop platform, so the published library (and
      // livery-mcp's zip, built on Linux) renders on Linux, macOS and Windows. Never
      // compose.desktop.currentOs here: it would publish the build machine's platform as
      // everyone's. Compose 1.13 brings them all as skiko-awt-runtime-all; on the stable 1.12 line
      // they are listed per platform, at the skiko version Compose resolves.
      api(compose.desktop.common)
      listOf("linux-x64", "linux-arm64", "macos-x64", "macos-arm64", "windows-x64").forEach {
        runtimeOnly("org.jetbrains.skiko:skiko-awt-runtime-$it:${libs.versions.skiko.get()}")
      }
    }
    jvmTest.dependencies {
      implementation(kotlin("test"))
      implementation(compose.desktop.currentOs)
    }
  }
}

// -Plivery.render.out=<dir> keeps the test renders, to look at them.
tasks.withType<Test>().configureEach {
  // On Linux only these fonts are there, whatever the machine has: the same text on any of them.
  environment("FONTCONFIG_FILE", file("src/jvmTest/fonts/fonts.conf").absolutePath)
  inputs.dir("src/jvmTest/fonts")
  providers.gradleProperty("livery.render.out").orNull?.let { systemProperty("livery.render.out", it) }
}
apply(from = rootProject.file("gradle/sample-catalogs.gradle.kts"))
