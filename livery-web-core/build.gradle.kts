plugins {
  alias(libs.plugins.kotlin.multiplatform)
  alias(libs.plugins.testballoon)
  alias(libs.plugins.kotlin.serialization)
}

kotlin {
  jvmToolchain(17)
  jvm()
  @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class) wasmJs {
    browser { testTask { enabled = false } }
    binaries.library()
    generateTypeScriptDefinitions()
  }

  sourceSets {
    commonMain.dependencies {
      api(project(":livery-client"))
      api(project(":livery-instantiate"))
    }
    jvmTest.dependencies {
      implementation(kotlin("test"))
      implementation(libs.kotlinx.coroutines.test)
      implementation(project(":livery-publish"))
      // To give a test document a data-bound image.
      implementation(libs.rc.player.protocol)
    }
  }
}

// rc-players' TypeScript player, at the version its BOM pins. web/core/scripts/copy-player.mjs makes
// the module web/core ships from it.
val rcPlayerJs = configurations.dependencyScope("rcPlayerJs")
val rcPlayerJsZip = configurations.resolvable("rcPlayerJsZip") { extendsFrom(rcPlayerJs.get()) }

dependencies {
  rcPlayerJs(platform(libs.rc.players.bom))
  rcPlayerJs(variantOf(libs.rc.player.js.dist) { classifier("dist"); artifactType("zip") })
}

// Injected because the script's own zipTree would tie the task to the script, which the configuration
// cache refuses.
interface Archives {
  @get:Inject val operations: ArchiveOperations
}

val playerDist by tasks.registering(Sync::class) {
  val archives = objects.fileCollection().from(rcPlayerJsZip)
  val operations = objects.newInstance<Archives>().operations
  from(archives.elements.map { files -> files.map { operations.zipTree(it) } })
  into(layout.buildDirectory.dir("player-dist"))
  // The archive's name carries the version, which the shipped module's first line repeats.
  doLast { destinationDir.resolve("source.txt").writeText(archives.singleFile.name.removeSuffix("-dist.zip") + "\n") }
}

// The host-neutral Wasm module and JavaScript glue shipped by web/core.
val webDist by tasks.registering(Sync::class) {
  dependsOn(playerDist)
  val link = tasks.named<org.jetbrains.kotlin.gradle.targets.js.ir.KotlinJsIrLink>("compileProductionLibraryKotlinWasmJs")
  from(link.flatMap { it.destinationDirectory })
  include("*.mjs", "*.wasm", "*.d.mts")
  into(layout.buildDirectory.dir("web-dist"))
}

// The tests read the built sample catalogs (their captured designs are build output).
apply(from = rootProject.file("gradle/sample-catalogs.gradle.kts"))
