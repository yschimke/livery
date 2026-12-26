plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.testballoon)
}

// Experimental, and not published: car screens (Android Auto, Android Automotive OS) from a layout an
// app can change without a release. A layout maps a contract's data to the rows and grid items the
// car's own host draws, in the CEL subset projections use. See site/pages/use-cases/cars.md.
android {
  namespace = "ee.schimke.livery.car"
  compileSdk { version = release(37) { minorApiLevel = 1 } }
  defaultConfig {
    minSdk = 26
    aarMetadata { minCompileSdk = 36 }
  }
  // The car library reads its default item limits from resources.
  testOptions { unitTests.isIncludeAndroidResources = true }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}

kotlin { jvmToolchain(17) }

dependencies {
  api(project(":livery-client"))
  api(libs.androidx.car.app)
  implementation(project(":livery-projection"))
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.serialization.json)
  testImplementation(kotlin("test-junit5"))
  testImplementation(libs.robolectric.tests)
  testImplementation(libs.testballoon.integration.robolectric)
  testImplementation(libs.androidx.car.app.testing)
}

// Robolectric's Android 15 SDK, resolved by Gradle so the tests run offline, as in livery-launcher-widgets.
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
