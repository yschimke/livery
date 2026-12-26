plugins {
  alias(libs.plugins.android.library)
  // Glance Wear's empty-container capture, whose header a widget's document takes, is composable.
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.testballoon)
}

// Glance Wear widgets: Livery templates instantiated per widget container on the watch, through
// rc-players' rc-widget-core Wear frames and Glance Wear's raw-content path.
android {
  namespace = "ee.schimke.livery.widgets.wear"
  compileSdk { version = release(37) { minorApiLevel = 1 } }
  defaultConfig {
    minSdk = 30
    // Built against 37.1 for its dependencies; nothing here needs more than 36 of an app.
    aarMetadata { minCompileSdk = 36 }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
}

kotlin { jvmToolchain(17) }

dependencies {
  api(project(":livery-instantiate"))
  api(libs.glance.wear)
  api(libs.glance.wear.core)
  implementation(platform(libs.rc.players.bom))
  implementation(libs.rc.player.edit)
  implementation(libs.rc.player.protocol)
  implementation(libs.kotlinx.coroutines.core)
  // The prompt to update an old renderer is written on the watch.
  implementation(libs.compose.remote.creation.compose)

  testImplementation(kotlin("test-junit5"))
  testImplementation(libs.robolectric.tests)
  testImplementation(libs.testballoon.integration.robolectric)
  // The app's own text rasterizer, and AndroidX's player, which draws what was captured.
  testImplementation(libs.rc.player.compose)
  testImplementation(libs.compose.remote.core)
  testImplementation(libs.compose.remote.player.compose)
  testImplementation(libs.cmp.foundation)
  testImplementation(libs.androidx.activity.compose)
}

// The tests read the built sample catalogs (their captured designs are build output).
apply(from = rootProject.file("gradle/sample-catalogs.gradle.kts"))

// Robolectric's SDK, resolved by Gradle so the tests run offline.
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
  // -Plivery.render.out=<dir> keeps what the player drew, to look at it.
  providers.gradleProperty("livery.render.out").orNull?.let { systemProperty("livery.render.out", it) }
}
