plugins {
  alias(libs.plugins.kotlin.multiplatform)
  alias(libs.plugins.testballoon)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.android.kmp.library)
  alias(libs.plugins.androidx.baselineprofile)
}

kotlin {
  jvmToolchain(17)
  jvm()
  android {
    namespace = "ee.schimke.livery.client"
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
    // JDK crypto, file stores and the OkHttp engine, shared by the JVM and Android.
    val javaMain by creating {
      dependsOn(commonMain.get())
      dependencies { implementation(libs.ktor.client.okhttp) }
    }
    jvmMain.get().dependsOn(javaMain)
    androidMain.get().dependsOn(javaMain)
    // Ed25519, which Android reads no public keys for before 17.
    androidMain.dependencies { implementation(libs.tink.android) }
    // A custom source set turns off the default hierarchy, so the Apple one is declared too.
    val iosMain by creating {
      dependsOn(commonMain.get())
      dependencies { implementation(libs.ktor.client.darwin) }
    }
    iosArm64Main.get().dependsOn(iosMain)
    iosSimulatorArm64Main.get().dependsOn(iosMain)
    commonMain.dependencies {
      api(project(":livery-protocol"))
      api(libs.kotlinx.coroutines.core)
      api(libs.ktor.client.core)
      // ByteString is in Livery's API: a template's bytes are one immutable value with value equality.
      api(libs.okio)
    }
    wasmJsMain.dependencies { implementation(libs.ktor.client.js) }
    // ComponentPreviewFixtureTest: the bytes a catalog publishes for a captured template (its TemplateProcessors).
    jvmTest.dependencies { implementation(project(":livery-catalog")) }
    commonTest.dependencies {
      implementation(kotlin("test"))
      implementation(libs.kotlinx.coroutines.test)
      implementation(libs.ktor.client.mock)
    }
  }
}

// `-Plivery.conformance.update=true` rewrites conformance/ from this client's answers.
tasks.withType<Test>().configureEach {
  systemProperty("livery.conformance.update", providers.gradleProperty("livery.conformance.update").getOrElse("false"))
}

// The tests read the built sample catalogs (their captured designs are build output).
apply(from = rootProject.file("gradle/sample-catalogs.gradle.kts"))

// Ships this module's share of the baseline profile collected by flinging the sample catalog
// (livery-baselineprofile/README.md); normal builds only package the checked-in file.
baselineProfile {
  filter { include("ee.schimke.livery.client.**") }
  automaticGenerationDuringBuild = false
  saveInSrc = true
}

dependencies { baselineProfile(project(":livery-baselineprofile")) }
