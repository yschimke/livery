plugins {
  alias(libs.plugins.kotlin.multiplatform)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.testballoon)
  alias(libs.plugins.compose.multiplatform)
  alias(libs.plugins.compose.compiler)
}

// A slot over data that changes: rc-players' structured data as a contract's dataset, so a template
// repeats a list's rows itself and a change of one row is that row's alone. A prototype, not
// published: rc-players doesn't publish these modules yet (settings.gradle.kts, docs/LIVE_DATA.md).
kotlin {
  jvmToolchain(17)
  jvm()

  sourceSets.all {
    languageSettings.optIn("ee.schimke.composeai.rcdata.ExperimentalRcStructuredData")
    languageSettings.optIn("ee.schimke.composeai.rcplayer.compose.ExperimentalRcPlayerApi")
    languageSettings.optIn("ee.schimke.composeai.rcplayer.protocol.ExperimentalRcWireExtension")
    languageSettings.optIn("ee.schimke.composeai.rccreation.bridge.ExperimentalRcCreationApi")
  }

  sourceSets {
    commonMain.dependencies {
      api(project(":livery-compose"))
      implementation(project(":livery-instantiate"))
      api("ee.schimke.composeai:rc-structured-data-compose")
      implementation("ee.schimke.composeai:rc-reactive-data")
      implementation(libs.rc.player.edit)
      implementation(libs.cmp.runtime)
      implementation(libs.cmp.foundation)
      // Authoring and publishing (LiveValues, LiveTemplates): a build tool's half, here while this is a prototype.
      api(project(":livery-catalog"))
      api(project(":livery-capture-cmp"))
      api("ee.schimke.composeai:rc-structured-data-creation")
    }
    jvmTest.dependencies {
      implementation(kotlin("test"))
      implementation(compose.desktop.currentOs)
      implementation(libs.cmp.ui.test)
    }
  }
}

// `-Plive.measure=true` runs MeasureTest, which an ordinary run skips.
tasks.withType<Test>().configureEach { systemProperty("live.measure", providers.gradleProperty("live.measure").getOrElse("false")) }
