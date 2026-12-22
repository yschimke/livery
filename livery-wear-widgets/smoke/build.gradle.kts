// The Wear widget `scripts/wear-smoke.py` pins on an emulator: samples/wear's rows, bundled, with
// drawn avatars and a tap that says so in the log. Build-only; it is never published.
plugins {
  alias(libs.plugins.android.application)
  // The fallback is a Glance Wear document, written in Compose.
  alias(libs.plugins.compose.compiler)
}

android {
  namespace = "ee.schimke.livery.widgets.wear.smoke"
  compileSdk { version = release(37) { minorApiLevel = 1 } }
  defaultConfig {
    applicationId = "ee.schimke.livery.widgets.wear.smoke"
    minSdk = 30
    targetSdk = 36
    versionCode = 1
    versionName = "1.0"
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}

kotlin { jvmToolchain(17) }

val sampleCatalogs by configurations.creating { isCanBeConsumed = false }

dependencies {
  implementation(project(":livery-wear-widgets"))
  implementation(libs.compose.remote.creation.compose)
  implementation(libs.kotlinx.coroutines.core)
  sampleCatalogs(project(mapOf("path" to ":livery-capture-cmp", "configuration" to "sampleCatalogsElements")))
}

// The rows as built: the template's .rc is never committed.
abstract class SmokeAssets : DefaultTask() {
  @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val samples: ConfigurableFileCollection
  @get:OutputDirectory abstract val out: DirectoryProperty

  @TaskAction
  fun copy() {
    val wear = samples.singleFile.resolve("wear")
    wear.resolve("contracts/rows.json").copyTo(out.file("rows.json").get().asFile, overwrite = true)
    wear.resolve("designs/rows/wear-large.rc").copyTo(out.file("rows.rc").get().asFile, overwrite = true)
  }
}

val smokeAssets = tasks.register<SmokeAssets>("smokeAssets") { samples.from(sampleCatalogs) }

androidComponents { onVariants { it.sources.assets?.addGeneratedSourceDirectory(smokeAssets, SmokeAssets::out) } }
