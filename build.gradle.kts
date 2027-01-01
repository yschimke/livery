import com.gradleup.tapmoc.configureKotlinCompatibility
import com.vanniktech.maven.publish.MavenPublishBaseExtension
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask

plugins {
  alias(libs.plugins.kotlin.multiplatform) apply false
  alias(libs.plugins.kotlin.jvm) apply false
  alias(libs.plugins.kotlin.serialization) apply false
  alias(libs.plugins.compose.multiplatform) apply false
  alias(libs.plugins.compose.compiler) apply false
  alias(libs.plugins.android.kmp.library) apply false
  alias(libs.plugins.android.library) apply false
  alias(libs.plugins.android.application) apply false
  alias(libs.plugins.android.test) apply false
  alias(libs.plugins.androidx.baselineprofile) apply false
  alias(libs.plugins.maven.publish) apply false
  alias(libs.plugins.tapmoc) apply false
  alias(libs.plugins.testballoon) apply false
}

// A release sets -Plivery.version (the tag without its v); everything else builds a snapshot.
val liveryVersion = providers.gradleProperty("livery.version").getOrElse("0.1.0-SNAPSHOT")

allprojects {
  group = "ee.schimke.composeai"
  version = liveryVersion
}

/**
 * The libraries an app depends on, published to Maven Central as `ee.schimke.composeai:<module>`.
 * The CLIs (`livery-publish` as `livery`, `livery-mcp`) ship as distributions, but their code is a
 * library too: `livery-gradle-plugin` builds catalogs with `livery-publish`.
 */
val published = mapOf(
  ":livery-protocol" to ("Livery protocol" to "Wire types for server-driven Remote Compose templates: manifests, contracts, designs, targets, decisions, feeds, events"),
  ":livery-client" to ("Livery client" to "Fetch, verify, cache, select and bind Remote Compose templates: Kotlin Multiplatform"),
  ":livery-projection" to ("Livery projection" to "Draw data an app was released without: a catalog's CEL expressions turn a raw value into a contract's dataset, in a dependency-free CEL subset: Kotlin Multiplatform"),
  ":livery-compose" to ("Livery Compose" to "LiveryTemplate and LiverySlot over rc-players' Compose player: Compose Multiplatform"),
  ":livery-live" to ("Livery live data" to "Livery templates that follow an app's data as it changes, over rc-players' structured data: a contract from a class, a slot that redraws what changed. Experimental: Compose Multiplatform"),
  ":livery-live-capture" to ("Livery live data capture" to "Author and check live Livery templates with rc-players' Compose Multiplatform creation API. Experimental: JVM and Wasm"),
  ":livery-compose-material3" to ("Livery Compose Material 3" to "A Material 3 ColorScheme as Livery theme roles: Compose Multiplatform"),
  ":livery-share" to ("Livery share" to "A card, a template's or an app's own, as a sharp PNG in the platform's share sheet: Compose Multiplatform"),
  ":livery-catalog" to ("Livery catalog" to "Build, check and preview Livery catalogs from a source tree, with no file system: Kotlin Multiplatform"),
  ":livery-a2ui" to ("Livery A2UI" to "Livery contracts as A2UI components: their catalog schema, and the datasets and events that cross between A2UI and Livery"),
  ":livery-web-core" to ("Livery standalone web" to "Host-neutral Remote Compose preparation, binding and action routing for browser previews"),
  ":livery-web" to ("Livery web" to "Livery's A2UI pipeline for the web, compiled to Wasm with a JSON API for JavaScript: what @yschimke/livery-a2ui draws with"),
  ":livery-web-compose" to ("Livery web Compose" to "Optional in-page Compose Multiplatform renderer for @yschimke/livery-a2ui"),
  ":livery-embed" to ("Livery embed" to "Livery cards in native views for apps whose UI is neither Compose nor SwiftUI, driven with JSON: what the React Native and Flutter packages draw with"),
  ":livery-instantiate" to ("Livery instantiate" to "Write a slot's values and images into a template for widget hosts and snapshots"),
  ":livery-launcher-widgets" to ("Livery launcher widgets" to "Android launcher AppWidgets drawn from Livery templates"),
  ":livery-wear-widgets" to ("Livery Wear widgets" to "Glance Wear widgets drawn from Livery templates"),
  ":livery-notifications" to ("Livery notifications" to "Android notification bodies drawn from Livery templates"),
  ":livery-capture-core" to ("Livery capture core" to "What a captured Livery template is, whichever creation API made it: contract checks, the sidecar read from the document, and design folders that stay current"),
  ":livery-capture-cmp" to ("Livery capture (Compose Multiplatform)" to "Author Livery templates with rc-players' Compose Multiplatform creation API: contract-typed named values and capture per target on the JVM, Android and Wasm, with no AndroidX"),
  ":livery-uibuilder-capture" to ("Livery UI Builder capture" to "Compose UI Builder documents captured as Livery templates on the JVM, with no server: a generic .uid interpreter drawn with an app's own catalog components, host inputs bound to the contract"),
  ":livery-capture" to ("Livery capture (AndroidX)" to "Author Livery templates with AndroidX remote-creation-compose: contract-typed named values, capture per target, and catalog files that stay current"),
  ":livery-firebase" to ("Livery Firebase" to "Firebase Analytics, Remote Config experiments and Firestore frequency caps for Livery"),
  ":livery-datadog" to ("Livery Datadog" to "Livery events and template taps as Datadog RUM actions and errors"),
  ":livery-sentry" to ("Livery Sentry" to "Livery events as Sentry breadcrumbs, and Sentry's tag on each template slot"),
  ":livery-amplitude" to ("Livery Amplitude" to "Livery events in Amplitude, with experiment arms as user properties"),
  ":livery-mcp-core" to ("Livery MCP core" to "Livery's agent tools as a transport-free Model Context Protocol server, on any Okio file system: Kotlin Multiplatform"),
  ":livery-sessions-core" to ("Livery sessions core" to "Agent sessions: a person and an AI agent editing one thing together through a rendezvous both connect out to; links, codes, conversation, presence and long-polls, transport-free: Kotlin Multiplatform"),
  ":livery-sessions-server" to ("Livery sessions server" to "Agent sessions over HTTP on Ktor: the person's long-polled routes, the agent's MCP endpoint and a save file, with each kind of session an app registers"),
  ":livery-sessions-templates" to ("Livery sessions templates" to "Livery's own kind of agent session: an agent drafts a Remote Compose template for a contract and target, held to the gate for unsigned documents"),
  ":livery-kobento" to ("Livery Kobento" to "Kobento documents (AndroidX authoring JSON or .rc) as Livery templates: compiled on the JVM, checked for the target's player, scaffolded from a contract"),
  ":livery-render" to ("Livery render" to "Headless PNG renders of Livery templates on the JVM"),
  ":livery-verify" to ("Livery verify" to "Play Livery templates on the players apps ship them to, under Robolectric, and fail on their errors"),
  ":livery-publish" to ("Livery publisher" to "Validate, build and sign Livery catalogs (the livery CLI's library)"),
  ":livery-server" to ("Livery server" to "Optional JVM publication storage and Ktor hosting for immutable Remote Compose previews"),
  ":livery-host" to ("Livery host" to "Standalone Ktor HTTP server and environment adapter for Livery public component publications"),
  ":livery-gradle-plugin" to ("Livery Gradle plugin" to "Builds a Livery catalog into an app's assets at build time"),
  ":livery-bom" to ("Livery BOM" to "Version constraints for every Livery library, so an app aligns them with one coordinate"),
)

// Which modules a release publishes, and the version each is named at: see release-tasks.gradle.kts.
// It sets each published project's version, so it runs before the publishing configuration below.
extra["liveryPublishedPaths"] = published.keys.toList()
apply(from = "release-tasks.gradle.kts")

// Tests read the repository's own fixtures straight from the source tree: conformance/ (the
// cross-port gate's expected answers) and samples/ (catalogs, contracts, preview fixtures), as
// `File("../conformance/...")` and `File("../samples/...")`. Declared as inputs of every test task,
// so a change to them reruns the tests instead of a build-cache hit replaying an old pass.
val testFixtureDirs = mapOf("conformance" to "conformanceFixtures", "samples" to "sampleSources")
subprojects {
  tasks.withType<Test>().configureEach {
    for ((dir, property) in testFixtureDirs) {
      inputs.files(rootProject.fileTree(dir) { exclude("**/build/**", "**/.gradle/**", "**/local.properties") })
        .withPathSensitivity(PathSensitivity.RELATIVE)
        .withPropertyName(property)
    }
  }
}

// Every published library is built for the catalog's `kotlinCoreLibraries`. afterEvaluate, because the
// modules apply their Kotlin plugins in their own build files, which run after this one.
val kotlinFloor = libs.versions.kotlinCoreLibraries.get()
subprojects {
  if (path !in published || path == ":livery-bom") return@subprojects
  afterEvaluate {
    configureKotlinCompatibility(kotlinFloor)
    tasks.withType<KotlinCompilationTask<*>>().configureEach {
      // Kotlin warns that the floor's language version is deprecated; targeting it is deliberate.
      compilerOptions.freeCompilerArgs.add("-Xsuppress-version-warnings")
    }
  }
}

// test-only: begin
// Every test task runs on the JUnit Platform, which TestBalloon and `kotlin.test` map to. The BOM
// lifts the JUnit 5 that kotlin-test-junit5 asks for. Instrumented tests stay on JUnit 4, as
// AndroidX's runner does.
val junitBom = libs.junit.bom
val jvmTestConfigurations = setOf("testImplementation", "jvmTestImplementation", "androidHostTestImplementation")
subprojects {
  // Not compose-preview's own render tasks (`composePreviewRender`, ...), which are JUnit 4.
  tasks.withType<Test>().configureEach {
    if (!name.startsWith("composePreview")) useJUnitPlatform()
  }
  configurations.matching { it.name in jvmTestConfigurations }.configureEach {
    project.dependencies.add(name, project.dependencies.platform(junitBom))
  }
}

// A module that applies the TestBalloon plugin writes its tests as suites. On Android it runs them through JUnit 4, so host tests need
// the vintage engine: without it the suites are silently skipped.
val testBalloon = libs.testballoon.framework.core
val junit4 = libs.junit4
val junitVintage = libs.junit.vintage.engine
subprojects {
  pluginManager.withPlugin("de.infix.testBalloon") {
    configurations.matching { it.name == "testImplementation" || it.name == "commonTestImplementation" }
      .configureEach { project.dependencies.add(name, testBalloon) }
    val androidHostTest = if (pluginManager.hasPlugin("com.android.library")) "test" else "androidHostTest"
    configurations.matching { it.name == "${androidHostTest}Implementation" }
      .configureEach { project.dependencies.add(name, junit4) }
    configurations.matching { it.name == "${androidHostTest}RuntimeOnly" }
      .configureEach { project.dependencies.add(name, junitVintage) }
  }
}
// test-only: end

subprojects {
  val (title, about) = published[path] ?: return@subprojects
  apply(plugin = "com.vanniktech.maven.publish")
  extensions.configure<MavenPublishBaseExtension> {
    publishToMavenCentral(automaticRelease = true)
    if (!version.toString().endsWith("SNAPSHOT")) signAllPublications()
    coordinates("ee.schimke.composeai", name, version.toString())
    pom {
      name.set(title)
      description.set(about)
      url.set("https://github.com/yschimke/livery")
      inceptionYear.set("2026")
      licenses {
        license {
          name.set("The Apache License, Version 2.0")
          url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
          distribution.set("repo")
        }
      }
      developers {
        developer {
          id.set("yschimke")
          name.set("Yuri Schimke")
          url.set("https://github.com/yschimke")
        }
      }
      scm {
        url.set("https://github.com/yschimke/livery")
        connection.set("scm:git:https://github.com/yschimke/livery.git")
        developerConnection.set("scm:git:ssh://git@github.com/yschimke/livery.git")
      }
    }
  }
}
