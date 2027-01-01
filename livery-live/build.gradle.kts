plugins {
  alias(libs.plugins.kotlin.multiplatform)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.testballoon)
  alias(libs.plugins.android.kmp.library)
  alias(libs.plugins.compose.multiplatform)
  alias(libs.plugins.compose.compiler)
}

// Templates over data that changes (docs/LIVE_DATA.md): rc-players' structured data as a contract's
// dataset, so a template repeats a list's rows itself and a change of one row is that row's alone.
// What an app needs; livery-live-capture has the build's half. Experimental.
kotlin {
  jvmToolchain(17)
  jvm()
  android {
    namespace = "ee.schimke.livery.live"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    minSdk = 26
    // Built against 37.1 for its dependencies; nothing here needs more than 36 of an app.
    aarMetadata { minCompileSdk = 36 }
    withHostTest { isIncludeAndroidResources = true }
  }
  // Compiled for the browser; no headless browser in CI.
  @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class) wasmJs { browser { testTask { enabled = false } } }
  iosArm64()
  iosSimulatorArm64()

  sourceSets.all {
    languageSettings.optIn("ee.schimke.livery.live.ExperimentalLiveryLive")
    languageSettings.optIn("ee.schimke.composeai.rcdata.ExperimentalRcStructuredData")
    languageSettings.optIn("ee.schimke.composeai.rcplayer.protocol.ExperimentalRcWireExtension")
    languageSettings.optIn("ee.schimke.composeai.rcreactive.ExperimentalRcReactiveData")
    languageSettings.optIn("ee.schimke.composeai.rcplayer.compose.ExperimentalRcPlayerApi")
  }

  sourceSets {
    commonMain.dependencies {
      api(project(":livery-compose"))
      api(project.dependencies.platform(libs.rc.players.bom))
      api(libs.rc.structured.data.compose)
      implementation(libs.rc.reactive.data)
      implementation(libs.rc.player.edit)
      implementation(libs.cmp.runtime)
      implementation(libs.cmp.foundation)
    }
    // The app and the designs both tests play.
    jvmTest { kotlin.srcDir("src/hostTest/kotlin") }
    jvmTest.dependencies {
      implementation(kotlin("test"))
      implementation(project(":livery-live-capture"))
      implementation(compose.desktop.currentOs)
      implementation(libs.cmp.ui.test)
    }
    getByName("androidHostTest") {
      kotlin.srcDir("src/hostTest/kotlin")
      dependencies {
        implementation(kotlin("test-junit5"))
        implementation(project(":livery-live-capture"))
        implementation(libs.androidx.activity.compose)
        implementation(libs.robolectric.tests)
        implementation(libs.testballoon.integration.robolectric)
      }
    }
  }
}

// The Wasm browser test task is off (see wasmJs above); livery-compose does the same.
tasks.matching { it.name == "checkComposeUiTestConfigurationForWasmJs" }.configureEach { enabled = false }

// `-Plive.measure=true` runs MeasureTest, which an ordinary run skips.
tasks.withType<Test>().configureEach { systemProperty("live.measure", providers.gradleProperty("live.measure").getOrElse("false")) }

// Robolectric's SDK resolved with Gradle, as in livery-share.
val robolectricSdk by configurations.creating {
  isCanBeConsumed = false
  isTransitive = false
}
dependencies { robolectricSdk(libs.robolectric.sdk35) }
val prepareRobolectricSdk by tasks.registering(Sync::class) {
  from(robolectricSdk)
  into(layout.buildDirectory.dir("robolectric-sdk"))
}
tasks.withType<Test>().matching { it.name.contains("Android") }.configureEach {
  dependsOn(prepareRobolectricSdk)
  systemProperty("robolectric.offline", "true")
  // For every suite: TestBalloon has no graphics mode of its own.
  systemProperty("robolectric.graphicsMode", "NATIVE")
  systemProperty("robolectric.dependency.dir", layout.buildDirectory.dir("robolectric-sdk").get().asFile.absolutePath)
}
