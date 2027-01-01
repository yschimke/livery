import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

plugins {
  alias(libs.plugins.kotlin.multiplatform)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.testballoon)
  alias(libs.plugins.android.kmp.library)
  alias(libs.plugins.compose.multiplatform)
  alias(libs.plugins.compose.compiler)
}

// Livery inside an app whose UI toolkit is neither Compose nor SwiftUI: a session and a card, driven
// with JSON, drawn in a native view. packages/react-native and packages/flutter are thin wrappers
// over it, so selection, trust, binding and the action gate are never written again in JavaScript or
// Dart. Android apps get it as an AAR; iOS apps as the LiveryEmbed XCFramework
// (`:livery-embed:assembleLiveryEmbedReleaseXCFramework`, on a Mac).
kotlin {
  jvmToolchain(17)
  jvm()
  android {
    namespace = "ee.schimke.livery.embed"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    minSdk = 26
    aarMetadata { minCompileSdk = 36 }
    withHostTest { isIncludeAndroidResources = true }
  }
  val xcframework = XCFramework("LiveryEmbed")
  listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
    target.binaries.framework {
      baseName = "LiveryEmbed"
      // Static, so an app links one binary and its CocoaPods setting doesn't matter.
      isStatic = true
      binaryOption("bundleId", "ee.schimke.livery.embed")
      xcframework.add(this)
    }
  }

  sourceSets {
    // Ed25519, which Android reads no public keys for before 17; the views' owners (LiveryEmbedView).
    androidMain.dependencies {
      implementation(libs.tink.android)
      implementation(libs.androidx.lifecycle.runtime)
      implementation(libs.androidx.savedstate)
    }
    commonMain.dependencies {
      // Not `api`: a host sees only this module's own functions, so an app on an older Kotlin than
      // the players were built with can still compile against it.
      implementation(project(":livery-compose"))
      implementation(project(":livery-a2ui"))
      implementation(libs.cmp.runtime)
      implementation(libs.cmp.foundation)
      implementation(libs.kotlinx.serialization.json)
    }
    jvmTest.dependencies {
      implementation(kotlin("test"))
      implementation(project(":livery-publish"))
      implementation(compose.desktop.currentOs)
      implementation(libs.cmp.ui.test)
    }
    getByName("androidHostTest").dependencies {
      implementation(kotlin("test-junit5"))
      implementation(project(":livery-publish"))
      implementation(libs.robolectric.tests)
      implementation(libs.testballoon.integration.robolectric)
    }
  }
}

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
  systemProperty("robolectric.graphicsMode", "NATIVE")
  systemProperty("robolectric.dependency.dir", layout.buildDirectory.dir("robolectric-sdk").get().asFile.absolutePath)
}

// The tests read the built sample catalogs (their captured designs are build output).
apply(from = rootProject.file("gradle/sample-catalogs.gradle.kts"))

// -Plivery.render.out=<dir> keeps the test renders, to look at them.
tasks.withType<Test>().configureEach {
  providers.gradleProperty("livery.render.out").orNull?.let { systemProperty("livery.render.out", it) }
}

// The answer the React Native and Flutter packages' tests are given; -Plivery.components.update=true writes it.
tasks.named<Test>("jvmTest") {
  val components = rootProject.layout.projectDirectory.file("packages/test-data/components.json")
  inputs.files(components)
  systemProperty("livery.components.file", components.asFile.absolutePath)
  providers.gradleProperty("livery.components.update").orNull?.let { systemProperty("livery.components.update", it) }
}
