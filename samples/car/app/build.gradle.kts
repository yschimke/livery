// The car sample: `./gradlew :samples-car:assembleDebug`. Never published.
plugins {
  alias(libs.plugins.android.application)
}

val carAssets = tasks.register<Sync>("carAssets") {
  from("../contracts") { into("contracts") }
  from("../layouts") { into("layouts") }
  into(layout.buildDirectory.dir("generated/car"))
}

android {
  namespace = "ee.schimke.livery.samples.car"
  compileSdk { version = release(37) { minorApiLevel = 1 } }
  defaultConfig {
    applicationId = "ee.schimke.livery.samples.car"
    minSdk = 26
    targetSdk = 37
    versionCode = 1
    versionName = "1.0"
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  sourceSets.getByName("main").assets.directories.add("build/generated/car")
}

kotlin { jvmToolchain(17) }

dependencies {
  implementation(project(":livery-car"))
  implementation(libs.androidx.car.app.projected)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.serialization.json)
}

tasks.matching { it.name.endsWith("Assets") && it.name != "carAssets" || it.name.contains("Lint", ignoreCase = true) }
  .configureEach { dependsOn(carAssets) }
