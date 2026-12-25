package ee.schimke.livery.compose.material3

import de.infix.testBalloon.framework.core.testSuite
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import ee.schimke.livery.client.Bindings
import ee.schimke.livery.client.DecisionContext
import ee.schimke.livery.client.Experiments
import ee.schimke.livery.protocol.Arm
import ee.schimke.livery.protocol.Experiment
import ee.schimke.livery.protocol.Manifest
import ee.schimke.livery.protocol.NamedValue
import ee.schimke.livery.protocol.ThemeRoles
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds

val LiveryMaterialThemeTest by testSuite {
  test("drops a theme that expired while loading fonts") {
    kotlinx.coroutines.test.runTest {
        val time = kotlin.time.TestTimeSource()
        val start = time.markNow()
        val season = Experiment("winter", listOf(Arm("on", theme = "snow")), endEpochMs = 10)
        val catalog = Manifest(catalog = "test", serial = 1, generatedAtEpochMs = 0, expiresAtEpochMs = 100,
          experiments = listOf(season))
        val experiments = Experiments({ catalog }, { DecisionContext(start.elapsedNow().inWholeMilliseconds, "android", "en", 1, "u") })
        val seen = mutableListOf<String>()
        observeThemes(experiments, { seen.add(it) }, time) { arm ->
          time += 12.milliseconds
          arm?.theme ?: "normal"
        }
        assertEquals(listOf("normal"), seen)
      }
  }

  test("every material3 role in order") {
    val theme = lightColorScheme().toLiveryTheme()
    assertEquals(ThemeRoles.MATERIAL3, theme.values.keys.toList())
  }

  test("roles are the schemes colours as argb") {
    val scheme = lightColorScheme(primary = Color(0xFF6750A4), onSurfaceVariant = Color(0xFF49454F), surfaceContainerHigh = Color(0xFFECE6F0))
    val theme = scheme.toLiveryTheme().values
    assertEquals(NamedValue.Color(0xFF6750A4), theme[ThemeRoles.PRIMARY])
    assertEquals(NamedValue.Color(0xFF49454F), theme[ThemeRoles.ON_SURFACE_VARIANT])
    assertEquals(NamedValue.Color(0xFFECE6F0), theme[ThemeRoles.SURFACE_CONTAINER_HIGH])
  }

  test("surface is the card surface") {
    val scheme = darkColorScheme(surface = Color(0xFF141218), surfaceContainerHigh = Color(0xFF2B2930))
    assertEquals(NamedValue.Color(0xFF2B2930), scheme.toLiveryTheme().values[ThemeRoles.SURFACE])
    assertEquals(NamedValue.Color(0xFF141218), scheme.toLiveryTheme(surface = scheme.surface).values[ThemeRoles.SURFACE])
  }

  test("translucent colours keep their alpha") {
    val theme = lightColorScheme(scrim = Color(0x80000000)).toLiveryTheme().values
    assertEquals(NamedValue.Color(0x80000000), theme[ThemeRoles.SCRIM])
  }

  test("a scheme round trips through its theme") {
    val scheme = darkColorScheme(primary = Color(0xFF7F52FF), surface = Color(0xFF141218), surfaceContainerHigh = Color(0xFF2B2930))
    // With surface as the screen both ways, every role comes back.
    val theme = scheme.toLiveryTheme(surface = scheme.surface)
    assertEquals(theme, lightColorScheme().withLiveryTheme(theme, surfaceIsCard = false).toLiveryTheme(surface = scheme.surface))
  }

  test("a pack of a few roles keeps the rest") {
    val base = lightColorScheme()
    val pack = Bindings(mapOf(ThemeRoles.PRIMARY to NamedValue.Color(0xFF6B3CF0), ThemeRoles.ON_SURFACE to NamedValue.Color(0xFF19191C)))
    val themed = base.withLiveryTheme(pack)
    assertEquals(Color(0xFF6B3CF0), themed.primary)
    assertEquals(Color(0xFF19191C), themed.onSurface)
    assertEquals(base.secondary, themed.secondary)
    assertEquals(base.onPrimary, themed.onPrimary)
  }

  test("a packs surface is the cards unless it is the screens") {
    val base = lightColorScheme()
    val pack = Bindings(mapOf(ThemeRoles.SURFACE to NamedValue.Color(0xFFEDDEE8)))
    assertEquals(Color(0xFFEDDEE8), base.withLiveryTheme(pack).surfaceContainerHigh)
    assertEquals(base.surface, base.withLiveryTheme(pack).surface)
    assertEquals(Color(0xFFEDDEE8), base.withLiveryTheme(pack, surfaceIsCard = false).surface)
    assertEquals(base.surfaceContainerHigh, base.withLiveryTheme(pack, surfaceIsCard = false).surfaceContainerHigh)
  }

  test("a non colour value is ignored") {
    val base = lightColorScheme()
    val themed = base.withLiveryTheme(Bindings(mapOf(ThemeRoles.PRIMARY to NamedValue.Str("not a colour"))))
    assertEquals(base.toLiveryTheme(), themed.toLiveryTheme())
  }

  test("shapes and typography overlay from theme pack") {
    val halloween = Bindings(
      mapOf(
        ThemeRoles.PRIMARY to NamedValue.Color(0xFFFF6D00),
        ThemeRoles.SHAPE_MEDIUM to NamedValue.F(2f),
        ThemeRoles.SHAPE_LARGE to NamedValue.I(0),
        ThemeRoles.FONT_DISPLAY to NamedValue.Str("Creepster"),
        ThemeRoles.FONT_BODY to NamedValue.Str("serif"),
      ),
    )
    val baseShapes = androidx.compose.material3.Shapes()
    val themedShapes = baseShapes.withLiveryTheme(halloween)
    assertEquals(androidx.compose.foundation.shape.RoundedCornerShape(androidx.compose.ui.unit.Dp(2f)), themedShapes.medium)
    assertEquals(androidx.compose.foundation.shape.RoundedCornerShape(androidx.compose.ui.unit.Dp(0f)), themedShapes.large)
    assertEquals(baseShapes.small, themedShapes.small)

    val customDisplay = androidx.compose.ui.text.font.FontFamily.Cursive
    val baseType = androidx.compose.material3.Typography()
    val themedType = baseType.withLiveryTheme(halloween, fonts = mapOf("creepster" to customDisplay))
    assertEquals(customDisplay, themedType.displayLarge.fontFamily)
    assertEquals(customDisplay, themedType.headlineMedium.fontFamily)
    assertEquals(customDisplay, themedType.titleSmall.fontFamily)
    assertEquals(androidx.compose.ui.text.font.FontFamily.Serif, themedType.bodyLarge.fontFamily)
    assertEquals(androidx.compose.ui.text.font.FontFamily.Serif, themedType.labelMedium.fontFamily)
  }

  test("livery theme state and heading font fallback") {
    val lightPack = ee.schimke.livery.protocol.ThemePack(
      id = "brand-light",
      title = "Brand Light",
      mode = "light",
      values = mapOf(ThemeRoles.PRIMARY to NamedValue.Color(0xFF6750A4)),
    )
    val darkPack = ee.schimke.livery.protocol.ThemePack(
      id = "brand-dark",
      title = "Brand Dark",
      mode = "dark",
      values = mapOf(ThemeRoles.PRIMARY to NamedValue.Color(0xFFD0BCFF)),
    )
    val light = ResolvedLiveryTheme(ee.schimke.livery.client.LoadedTheme(lightPack, Bindings(lightPack.values)))
    val dark = ResolvedLiveryTheme(
      ee.schimke.livery.client.LoadedTheme(darkPack, Bindings(darkPack.values)),
      experiments = mapOf("halloween_2026" to "on"),
    )
    val state = LiveryThemeState(light = light, dark = dark)
    assertEquals(Color(0xFF6750A4), state.seedColor)
    assertEquals(light, state.forMode(darkTheme = false))
    assertEquals(dark, state.forMode(darkTheme = true))
    assertEquals(true, state.isFromExperiment)

    // When a pack omits theme.font.display, fallbackHeadingFont applies to headings only.
    val baseType = androidx.compose.material3.Typography()
    val withFallback = light.applyTo(baseType, fallbackHeadingFont = androidx.compose.ui.text.font.FontFamily.Monospace)
    assertEquals(androidx.compose.ui.text.font.FontFamily.Monospace, withFallback.displayLarge.fontFamily)
    assertEquals(androidx.compose.ui.text.font.FontFamily.Monospace, withFallback.headlineSmall.fontFamily)
    assertEquals(androidx.compose.ui.text.font.FontFamily.Monospace, withFallback.titleMedium.fontFamily)
    assertEquals(baseType.bodyLarge.fontFamily, withFallback.bodyLarge.fontFamily)
    assertEquals(baseType.labelMedium.fontFamily, withFallback.labelMedium.fontFamily)
  }
}
