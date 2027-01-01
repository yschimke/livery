plugins {
  alias(libs.plugins.kotlin.multiplatform)
  alias(libs.plugins.compose.multiplatform)
  alias(libs.plugins.compose.compiler)
}

// The build's half of live templates (docs/LIVE_DATA.md): authoring one over the app's own class,
// capturing it and checking what it reads against its contract. livery-live's tests cover it.
kotlin {
  jvmToolchain(17)
  jvm()
  @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class) wasmJs { browser { testTask { enabled = false } } }

  sourceSets.all {
    languageSettings.optIn("ee.schimke.livery.live.ExperimentalLiveryLive")
    languageSettings.optIn("ee.schimke.composeai.rcdata.ExperimentalRcStructuredData")
    languageSettings.optIn("ee.schimke.composeai.rcplayer.protocol.ExperimentalRcWireExtension")
    languageSettings.optIn("ee.schimke.composeai.rccreation.bridge.ExperimentalRcCreationApi")
  }

  sourceSets {
    commonMain.dependencies {
      api(project(":livery-live"))
      api(project(":livery-catalog"))
      api(project(":livery-capture-cmp"))
      api(project.dependencies.platform(libs.rc.players.bom))
      api(libs.rc.structured.data.creation)
      implementation(project(":livery-instantiate"))
      implementation(libs.rc.player.edit)
      implementation(libs.cmp.runtime)
    }
  }
}

// The Wasm browser test task is off (see wasmJs above); livery-compose does the same.
tasks.matching { it.name == "checkComposeUiTestConfigurationForWasmJs" }.configureEach { enabled = false }
