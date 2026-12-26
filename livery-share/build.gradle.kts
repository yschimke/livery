plugins {
  alias(libs.plugins.kotlin.multiplatform)
  alias(libs.plugins.testballoon)
  alias(libs.plugins.android.kmp.library)
  alias(libs.plugins.compose.multiplatform)
  alias(libs.plugins.compose.compiler)
}

// A card as a picture, and the platform's share sheet for it. It draws nothing of its own and needs
// nothing of Livery's: a LiveryTemplate and an app's own composable are captured the same way, so an
// app can share a slot whether a design or its fallback drew it.
kotlin {
  jvmToolchain(17)
  android {
    namespace = "ee.schimke.livery.share"
    // Compose Multiplatform's AndroidX artifacts need 37.1.
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    minSdk = 26
    // Built against 37.1 for its dependencies; nothing here needs more than 36 of an app.
    aarMetadata { minCompileSdk = 36 }
    // The provider's paths (res/xml).
    androidResources { enable = true }
    withHostTest { isIncludeAndroidResources = true }
  }
  jvm()
  // Compiled for the browser; no headless browser in CI.
  @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class) wasmJs { browser { testTask { enabled = false } } }
  iosArm64()
  iosSimulatorArm64()

  sourceSets {
    // Skia encodes the PNG everywhere but Android.
    val skikoMain by creating { dependsOn(commonMain.get()) }
    jvmMain.get().dependsOn(skikoMain)
    wasmJsMain.get().dependsOn(skikoMain)
    // A custom source set turns off the default hierarchy, so the Apple targets are wired here.
    val iosMain by creating { dependsOn(skikoMain) }
    iosArm64Main.get().dependsOn(iosMain)
    iosSimulatorArm64Main.get().dependsOn(iosMain)
    commonMain.dependencies {
      api(libs.cmp.ui)
      implementation(libs.cmp.runtime)
      implementation(libs.kotlinx.coroutines.core)
    }
    androidMain.dependencies { implementation(libs.androidx.core) }
    jvmTest.dependencies {
      implementation(kotlin("test"))
      implementation(compose.desktop.currentOs)
      implementation(libs.cmp.foundation)
      implementation(libs.cmp.ui.test)
    }
    getByName("androidHostTest").dependencies {
      implementation(kotlin("test-junit5"))
      implementation(libs.robolectric.tests)
      implementation(libs.testballoon.integration.robolectric)
    }
  }
}

// The Wasm browser test task is off (see wasmJs above); livery-compose does the same.
tasks.matching { it.name == "checkComposeUiTestConfigurationForWasmJs" }.configureEach { enabled = false }

// Robolectric's SDK resolved with Gradle, as in livery-launcher-widgets.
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
