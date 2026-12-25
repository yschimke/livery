plugins {
  alias(libs.plugins.kotlin.multiplatform)
  alias(libs.plugins.testballoon)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.android.kmp.library)
}

// Projections (docs/PROJECTIONS.md): a catalog's CEL expressions that turn data an app has never
// seen (a record type, an embed kind) into a contract's dataset, so an old app can draw it. Pure
// Kotlin on every platform the clients run on; the CEL subset has no dependencies of its own.
kotlin {
  jvmToolchain(17)
  jvm()
  android {
    namespace = "ee.schimke.livery.projection"
    // Compose Multiplatform's AndroidX artifacts need 37.1; OkHttp 5 needs 37.
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    minSdk = 26
    // Built against 37.1 for its dependencies; nothing here needs more than 36 of an app.
    aarMetadata { minCompileSdk = 36 }
  }
  // Compiled for the browser; its tests are the common ones, run on the JVM (no headless browser in CI).
  @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class) wasmJs { browser { testTask { enabled = false } } }
  iosArm64()
  iosSimulatorArm64()

  sourceSets {
    commonMain.dependencies {
      api(project(":livery-protocol"))
      api(project(":livery-client"))
    }
    commonTest.dependencies { implementation(kotlin("test")) }
  }
}
