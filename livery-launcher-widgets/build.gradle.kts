plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.testballoon)
}

// Launcher AppWidgets: Livery templates instantiated per widget size and handed to the launcher as
// native draw instructions or a snapshot, without AndroidX authoring libraries.
android {
  namespace = "ee.schimke.livery.widgets.launcher"
  compileSdk { version = release(37) { minorApiLevel = 1 } }
  defaultConfig {
    minSdk = 26
    // Built against 37.1 for its dependencies; nothing here needs more than 36 of an app.
    aarMetadata { minCompileSdk = 36 }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}

kotlin { jvmToolchain(17) }

dependencies {
  api(project(":livery-instantiate"))
  implementation(platform(libs.rc.players.bom))
  implementation(libs.rc.widget.launcher.core)
  implementation(libs.kotlinx.coroutines.android)
  testImplementation(kotlin("test-junit5"))
  testImplementation(libs.robolectric.tests)
  testImplementation(libs.testballoon.integration.robolectric)
}

// Resolve the pre-draw-instructions launcher SDK with Gradle, as in livery-capture.
val robolectricSdk by configurations.creating {
  isCanBeConsumed = false
  isTransitive = false
}
dependencies { robolectricSdk(libs.robolectric.sdk35) }
val prepareRobolectricSdk by tasks.registering(Sync::class) {
  from(robolectricSdk)
  into(layout.buildDirectory.dir("robolectric-sdk"))
}
tasks.withType<Test>().configureEach {
  dependsOn(prepareRobolectricSdk)
  systemProperty("robolectric.offline", "true")
  // For every suite: TestBalloon has no graphics mode of its own.
  systemProperty("robolectric.graphicsMode", "NATIVE")
  systemProperty("robolectric.dependency.dir", layout.buildDirectory.dir("robolectric-sdk").get().asFile.absolutePath)
}
