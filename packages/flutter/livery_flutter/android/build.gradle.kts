import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins { id("com.android.library") }

// The Livery release this package belongs to. A `liveryVersion` Gradle property picks another.
val liveryVersion = providers.gradleProperty("liveryVersion").orNull
  ?: file("../pubspec.yaml").readLines().first { it.startsWith("version:") }.substringAfter(':').trim()

android {
  namespace = "ee.schimke.livery.flutter"
  // What the Compose libraries under livery-embed ask for. The app needs it too (README.md).
  compileSdk { version = release(37) { minorApiLevel = 1 } }
  // Livery's own. An app that still supports Android 7 has to raise its minSdk to 26.
  defaultConfig { minSdk = 26 }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  sourceSets { getByName("main") { java.srcDirs("src/main/kotlin") } }
}

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

dependencies {
  // A release publishes only the modules that changed, and its BOM names each one's version.
  implementation(platform("ee.schimke.composeai:livery-bom:$liveryVersion"))
  implementation("ee.schimke.composeai:livery-embed")
}
