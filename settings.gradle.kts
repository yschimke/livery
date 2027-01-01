rootProject.name = "livery"

pluginManagement {
  repositories {
    google {
      mavenContent {
        includeGroupAndSubgroups("androidx")
        includeGroupAndSubgroups("com.android")
        includeGroupAndSubgroups("com.google")
      }
    }
    gradlePluginPortal()
    mavenCentral()
  }
}

dependencyResolutionManagement {
  repositories {
    google {
      mavenContent {
        includeGroupAndSubgroups("androidx")
        includeGroupAndSubgroups("com.android")
        includeGroupAndSubgroups("com.google")
      }
    }
    mavenCentral()
    // The Compose Multiplatform port of A2UI (yschimke/a2ui-catalog's vendor/), for
    // livery-a2ui-compose's JVM target: a static Maven repository, exclusively for that group.
    exclusiveContent {
      forRepository {
        maven("https://raw.githubusercontent.com/yschimke/a2ui-catalog-out/a2ui-cmp-maven")
      }
      filter { includeGroup("ee.schimke.a2uicmp") }
    }
  }
}

include(":livery-protocol")
include(":livery-client")
include(":livery-projection")
include(":livery-catalog")
include(":livery-publish")
include(":livery-server")
include(":livery-host")
include(":livery-compose")
include(":livery-compose-material3")
// The AndroidX View and embedded Remote Compose players behind LiveryPlayer. Not published while they are alpha.
include(":livery-share")
include(":livery-androidx-players")
include(":livery-a2ui")
include(":livery-a2ui-compose")
// Livery for React Native and Flutter (packages/): one native view and session behind both.
include(":livery-embed")
include(":livery-web")
include(":livery-web-core")
include(":livery-web-compose")
include(":livery-instantiate")
include(":livery-launcher-widgets")
include(":livery-wear-widgets")
// The widget scripts/wear-smoke.py pins on a Wear emulator. Not published.
include(":livery-wear-smoke")
project(":livery-wear-smoke").projectDir = file("livery-wear-widgets/smoke")
include(":livery-notifications")
include(":livery-car")
include(":livery-firebase")
include(":livery-datadog")
include(":livery-sentry")
include(":livery-amplitude")
include(":livery-capture-core")
include(":livery-capture-cmp")
include(":livery-capture")
include(":livery-uibuilder-capture")
include(":livery-render")
include(":livery-mcp-core")
include(":livery-mcp")
// Agent sessions (docs/SESSIONS.md): optional, like livery-mcp. The transport-free core first.
include(":livery-sessions-core")
include(":livery-sessions-server")
include(":livery-sessions-templates")
include(":livery-uibuilder")
// Kobento documents (its authoring JSON or compiled .rc) as Livery templates: optional, like livery-uibuilder.
include(":livery-kobento")
include(":livery-review")
include(":livery-verify")
include(":livery-gradle-plugin")
include(":livery-bom")
// Baseline profiles for the published Android libraries: an app that plays the sample catalog, and
// the generator that flings it. Neither is published. See livery-baselineprofile/README.md.
include(":livery-baselineprofile-host")
project(":livery-baselineprofile-host").projectDir = file("livery-baselineprofile/host")
include(":livery-baselineprofile")
project(":livery-baselineprofile").projectDir = file("livery-baselineprofile/generator")
// Livery templates against their Compose UI twins, flung on a device or emulator.
include(":livery-benchmark")
project(":livery-benchmark").projectDir = file("livery-baselineprofile/benchmark")
// The A2UI sample app on Compose (samples/a2ui). Neither module is published.
include(":samples-a2ui-desktop")
project(":samples-a2ui-desktop").projectDir = file("samples/a2ui/compose/desktop")
include(":samples-a2ui-android")
project(":samples-a2ui-android").projectDir = file("samples/a2ui/compose/android")
// The car sample (samples/car): livery-car on Android Auto. Never published.
include(":samples-car")
project(":samples-car").projectDir = file("samples/car/app")

// Live data (docs/LIVE_DATA.md): Livery over rc-players' structured and reactive data, which are not
// published yet, so it builds only in a workspace: -Plivery.rcPlayers=<an rc-players checkout> builds
// everything here against that source instead of the published players, and adds the module.
providers.gradleProperty("livery.rcPlayers").orNull?.let { rcPlayers ->
  include(":livery-live")
  // Every module by its name, which is its artifact's: Gradle finds the published ones by itself only
  // where no rule is written, and the experimental ones, which have no coordinates yet, need one.
  val modules = Regex("""include\(":(rc-[a-z0-9-]+)"\)""").findAll(file(rcPlayers).resolve("settings.gradle.kts").readText()).map { it.groupValues[1] }.toList()
  includeBuild(rcPlayers) {
    dependencySubstitution {
      for (module in modules) substitute(module("ee.schimke.composeai:$module")).using(project(":$module"))
    }
  }
}
