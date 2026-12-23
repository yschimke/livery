// The A2UI sample on Android: `./gradlew :samples-a2ui-android:installDebug`. Never published.
plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
}

val messages = tasks.register<Sync>("messages") {
  from("../../messages.json")
  into(layout.buildDirectory.dir("generated/messages"))
}

android {
  namespace = "ee.schimke.livery.samples.a2ui"
  compileSdk { version = release(37) { minorApiLevel = 1 } }
  defaultConfig {
    applicationId = "ee.schimke.livery.samples.a2ui"
    // JavaCrypto checks the catalog's Ed25519 signature with the platform, which has it from API 33.
    minSdk = 33
    targetSdk = 37
    versionCode = 1
    versionName = "1.0"
  }
  buildFeatures { compose = true }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  sourceSets.getByName("main").kotlin.directories.add("../shared/kotlin")
  sourceSets.getByName("main").resources.directories.add("build/generated/messages")
}

kotlin { jvmToolchain(17) }

dependencies {
  implementation(project(":livery-a2ui-compose"))
  implementation(libs.a2ui.material3)
  implementation(libs.a2ui.androidx.material3)
  implementation(libs.androidx.activity.compose)
  implementation(libs.kotlinx.serialization.json)
}

tasks.matching { it.name.endsWith("JavaRes") }.configureEach { dependsOn(messages) }
