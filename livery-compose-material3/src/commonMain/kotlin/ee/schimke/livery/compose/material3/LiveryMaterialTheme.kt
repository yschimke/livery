package ee.schimke.livery.compose.material3

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import ee.schimke.livery.client.Bindings
import ee.schimke.livery.protocol.NamedValue
import ee.schimke.livery.protocol.ThemeRoles

/**
 * This Material 3 scheme as Livery's theme roles ([ThemeRoles.MATERIAL3]): one colour value per
 * role, `theme.primary` from [ColorScheme.primary] and so on, to pass beside a slot's data (its
 * `extra` bindings) so a template drawn with `theme` `host` takes the app's colours, dynamic
 * colour included. A template reads only the roles its contract declares; the rest are ignored.
 *
 * [surface] is what `theme.surface` gets, the colour a template draws its card on. It defaults to
 * [ColorScheme.surfaceContainerHigh], not [ColorScheme.surface], so a card stands off the screen
 * behind it in light and dark; pass [ColorScheme.surface] for a template that is the screen.
 * `theme.surfaceContainerHigh` and the other containers are always their own colours.
 */
fun ColorScheme.toLiveryTheme(surface: Color = surfaceContainerHigh): Bindings =
  Bindings(
    linkedMapOf(
        ThemeRoles.PRIMARY to primary,
        ThemeRoles.ON_PRIMARY to onPrimary,
        ThemeRoles.PRIMARY_CONTAINER to primaryContainer,
        ThemeRoles.ON_PRIMARY_CONTAINER to onPrimaryContainer,
        ThemeRoles.INVERSE_PRIMARY to inversePrimary,
        ThemeRoles.SECONDARY to secondary,
        ThemeRoles.ON_SECONDARY to onSecondary,
        ThemeRoles.SECONDARY_CONTAINER to secondaryContainer,
        ThemeRoles.ON_SECONDARY_CONTAINER to onSecondaryContainer,
        ThemeRoles.TERTIARY to tertiary,
        ThemeRoles.ON_TERTIARY to onTertiary,
        ThemeRoles.TERTIARY_CONTAINER to tertiaryContainer,
        ThemeRoles.ON_TERTIARY_CONTAINER to onTertiaryContainer,
        ThemeRoles.BACKGROUND to background,
        ThemeRoles.ON_BACKGROUND to onBackground,
        ThemeRoles.SURFACE to surface,
        ThemeRoles.ON_SURFACE to onSurface,
        ThemeRoles.SURFACE_VARIANT to surfaceVariant,
        ThemeRoles.ON_SURFACE_VARIANT to onSurfaceVariant,
        ThemeRoles.SURFACE_TINT to surfaceTint,
        ThemeRoles.INVERSE_SURFACE to inverseSurface,
        ThemeRoles.INVERSE_ON_SURFACE to inverseOnSurface,
        ThemeRoles.ERROR to error,
        ThemeRoles.ON_ERROR to onError,
        ThemeRoles.ERROR_CONTAINER to errorContainer,
        ThemeRoles.ON_ERROR_CONTAINER to onErrorContainer,
        ThemeRoles.OUTLINE to outline,
        ThemeRoles.OUTLINE_VARIANT to outlineVariant,
        ThemeRoles.SCRIM to scrim,
        ThemeRoles.SURFACE_BRIGHT to surfaceBright,
        ThemeRoles.SURFACE_DIM to surfaceDim,
        ThemeRoles.SURFACE_CONTAINER to surfaceContainer,
        ThemeRoles.SURFACE_CONTAINER_HIGH to surfaceContainerHigh,
        ThemeRoles.SURFACE_CONTAINER_HIGHEST to surfaceContainerHighest,
        ThemeRoles.SURFACE_CONTAINER_LOW to surfaceContainerLow,
        ThemeRoles.SURFACE_CONTAINER_LOWEST to surfaceContainerLowest,
      )
      .mapValues { (_, color) -> NamedValue.Color(color.toArgb().toLong() and 0xFFFFFFFFL) }
  )

/**
 * This scheme with the colour roles [theme] sets (a theme pack's values, or any [Bindings] of
 * [ThemeRoles]), the inverse of [toLiveryTheme]: so an app's own composables can take the colours
 * its Livery templates draw with. A role [theme] doesn't set, or sets to a non-colour, keeps this
 * scheme's colour, so a pack of a few roles lays them over a scheme seeded from its primary.
 *
 * `theme.surface` is a card's colour, as [toLiveryTheme] sends it, so it becomes
 * [ColorScheme.surfaceContainerHigh] when [surfaceIsCard] (the default), and [ColorScheme.surface]
 * when the pack's surface is the screen. A `theme.surfaceContainerHigh` of its own wins either way.
 *
 * To take only some roles (say, only those with their `on` colour), filter [theme] first:
 * `withLiveryTheme(Bindings(theme.values.filterKeys { it in roles }))`.
 */
fun ColorScheme.withLiveryTheme(theme: Bindings, surfaceIsCard: Boolean = true): ColorScheme {
  fun role(name: String): Color? = (theme.values[name] as? NamedValue.Color)?.let { Color(it.argb) }
  val packSurface = role(ThemeRoles.SURFACE)
  return copy(
    primary = role(ThemeRoles.PRIMARY) ?: primary,
    onPrimary = role(ThemeRoles.ON_PRIMARY) ?: onPrimary,
    primaryContainer = role(ThemeRoles.PRIMARY_CONTAINER) ?: primaryContainer,
    onPrimaryContainer = role(ThemeRoles.ON_PRIMARY_CONTAINER) ?: onPrimaryContainer,
    inversePrimary = role(ThemeRoles.INVERSE_PRIMARY) ?: inversePrimary,
    secondary = role(ThemeRoles.SECONDARY) ?: secondary,
    onSecondary = role(ThemeRoles.ON_SECONDARY) ?: onSecondary,
    secondaryContainer = role(ThemeRoles.SECONDARY_CONTAINER) ?: secondaryContainer,
    onSecondaryContainer = role(ThemeRoles.ON_SECONDARY_CONTAINER) ?: onSecondaryContainer,
    tertiary = role(ThemeRoles.TERTIARY) ?: tertiary,
    onTertiary = role(ThemeRoles.ON_TERTIARY) ?: onTertiary,
    tertiaryContainer = role(ThemeRoles.TERTIARY_CONTAINER) ?: tertiaryContainer,
    onTertiaryContainer = role(ThemeRoles.ON_TERTIARY_CONTAINER) ?: onTertiaryContainer,
    background = role(ThemeRoles.BACKGROUND) ?: background,
    onBackground = role(ThemeRoles.ON_BACKGROUND) ?: onBackground,
    surface = (if (surfaceIsCard) null else packSurface) ?: surface,
    onSurface = role(ThemeRoles.ON_SURFACE) ?: onSurface,
    surfaceVariant = role(ThemeRoles.SURFACE_VARIANT) ?: surfaceVariant,
    onSurfaceVariant = role(ThemeRoles.ON_SURFACE_VARIANT) ?: onSurfaceVariant,
    surfaceTint = role(ThemeRoles.SURFACE_TINT) ?: surfaceTint,
    inverseSurface = role(ThemeRoles.INVERSE_SURFACE) ?: inverseSurface,
    inverseOnSurface = role(ThemeRoles.INVERSE_ON_SURFACE) ?: inverseOnSurface,
    error = role(ThemeRoles.ERROR) ?: error,
    onError = role(ThemeRoles.ON_ERROR) ?: onError,
    errorContainer = role(ThemeRoles.ERROR_CONTAINER) ?: errorContainer,
    onErrorContainer = role(ThemeRoles.ON_ERROR_CONTAINER) ?: onErrorContainer,
    outline = role(ThemeRoles.OUTLINE) ?: outline,
    outlineVariant = role(ThemeRoles.OUTLINE_VARIANT) ?: outlineVariant,
    scrim = role(ThemeRoles.SCRIM) ?: scrim,
    surfaceBright = role(ThemeRoles.SURFACE_BRIGHT) ?: surfaceBright,
    surfaceDim = role(ThemeRoles.SURFACE_DIM) ?: surfaceDim,
    surfaceContainer = role(ThemeRoles.SURFACE_CONTAINER) ?: surfaceContainer,
    surfaceContainerHigh = role(ThemeRoles.SURFACE_CONTAINER_HIGH) ?: (if (surfaceIsCard) packSurface else null) ?: surfaceContainerHigh,
    surfaceContainerHighest = role(ThemeRoles.SURFACE_CONTAINER_HIGHEST) ?: surfaceContainerHighest,
    surfaceContainerLow = role(ThemeRoles.SURFACE_CONTAINER_LOW) ?: surfaceContainerLow,
    surfaceContainerLowest = role(ThemeRoles.SURFACE_CONTAINER_LOWEST) ?: surfaceContainerLowest,
  )
}

/**
 * This [Shapes] with any corner radii [theme] sets (`theme.shape.extraSmall`..`extraLarge`, in dp):
 * a role [theme] leaves out keeps this shape's corner radius.
 */
fun androidx.compose.material3.Shapes.withLiveryTheme(theme: Bindings): androidx.compose.material3.Shapes {
  fun corner(name: String): androidx.compose.foundation.shape.CornerBasedShape? {
    val dp = when (val v = theme.values[name]) {
      is NamedValue.F -> v.value
      is NamedValue.I -> v.value.toFloat()
      is NamedValue.L -> v.value.toFloat()
      else -> null
    } ?: return null
    return androidx.compose.foundation.shape.RoundedCornerShape(androidx.compose.ui.unit.Dp(dp.coerceAtLeast(0f)))
  }
  return copy(
    extraSmall = corner(ThemeRoles.SHAPE_EXTRA_SMALL) ?: extraSmall,
    small = corner(ThemeRoles.SHAPE_SMALL) ?: small,
    medium = corner(ThemeRoles.SHAPE_MEDIUM) ?: medium,
    large = corner(ThemeRoles.SHAPE_LARGE) ?: large,
    extraLarge = corner(ThemeRoles.SHAPE_EXTRA_LARGE) ?: extraLarge,
  )
}

/**
 * This [Typography] with any font families [theme] sets (`theme.font.display` for
 * display/headline/title styles, `theme.font.body` for body/label styles). Families are resolved
 * first from [fonts] (case-insensitively, e.g. catalog font assets loaded by `LiveryResources`),
 * then from built-in system families (`sans-serif`, `serif`, `monospace`, `cursive`).
 */
fun androidx.compose.material3.Typography.withLiveryTheme(
  theme: Bindings,
  fonts: Map<String, androidx.compose.ui.text.font.FontFamily> = emptyMap(),
): androidx.compose.material3.Typography {
  val byLower = fonts.entries.associate { (k, v) -> k.lowercase() to v }
  fun family(name: String): androidx.compose.ui.text.font.FontFamily? {
    val raw = (theme.values[name] as? NamedValue.Str)?.value?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val key = raw.lowercase()
    return byLower[key] ?: when (key) {
      "sans-serif", "sans" -> androidx.compose.ui.text.font.FontFamily.SansSerif
      "serif" -> androidx.compose.ui.text.font.FontFamily.Serif
      "monospace", "mono" -> androidx.compose.ui.text.font.FontFamily.Monospace
      "cursive" -> androidx.compose.ui.text.font.FontFamily.Cursive
      "default" -> androidx.compose.ui.text.font.FontFamily.Default
      else -> null
    }
  }
  val display = family(ThemeRoles.FONT_DISPLAY)
  val body = family(ThemeRoles.FONT_BODY)
  if (display == null && body == null) return this
  return copy(
    displayLarge = display?.let { displayLarge.copy(fontFamily = it) } ?: displayLarge,
    displayMedium = display?.let { displayMedium.copy(fontFamily = it) } ?: displayMedium,
    displaySmall = display?.let { displaySmall.copy(fontFamily = it) } ?: displaySmall,
    headlineLarge = display?.let { headlineLarge.copy(fontFamily = it) } ?: headlineLarge,
    headlineMedium = display?.let { headlineMedium.copy(fontFamily = it) } ?: headlineMedium,
    headlineSmall = display?.let { headlineSmall.copy(fontFamily = it) } ?: headlineSmall,
    titleLarge = display?.let { titleLarge.copy(fontFamily = it) } ?: titleLarge,
    titleMedium = display?.let { titleMedium.copy(fontFamily = it) } ?: titleMedium,
    titleSmall = display?.let { titleSmall.copy(fontFamily = it) } ?: titleSmall,
    bodyLarge = body?.let { bodyLarge.copy(fontFamily = it) } ?: bodyLarge,
    bodyMedium = body?.let { bodyMedium.copy(fontFamily = it) } ?: bodyMedium,
    bodySmall = body?.let { bodySmall.copy(fontFamily = it) } ?: bodySmall,
    labelLarge = body?.let { labelLarge.copy(fontFamily = it) } ?: labelLarge,
    labelMedium = body?.let { labelMedium.copy(fontFamily = it) } ?: labelMedium,
    labelSmall = body?.let { labelSmall.copy(fontFamily = it) } ?: labelSmall,
  )
}

/** The [Color] stored under [role] in this [Bindings], or null when absent or not a colour. */
fun Bindings.color(role: String): Color? = (values[role] as? NamedValue.Color)?.let { Color(it.argb) }

/**
 * This [Typography] with [family] applied to heading styles (display, headline, and title),
 * leaving body and label styles untouched.
 */
fun androidx.compose.material3.Typography.withHeadingFont(
  family: androidx.compose.ui.text.font.FontFamily,
): androidx.compose.material3.Typography = copy(
  displayLarge = displayLarge.copy(fontFamily = family),
  displayMedium = displayMedium.copy(fontFamily = family),
  displaySmall = displaySmall.copy(fontFamily = family),
  headlineLarge = headlineLarge.copy(fontFamily = family),
  headlineMedium = headlineMedium.copy(fontFamily = family),
  headlineSmall = headlineSmall.copy(fontFamily = family),
  titleLarge = titleLarge.copy(fontFamily = family),
  titleMedium = titleMedium.copy(fontFamily = family),
  titleSmall = titleSmall.copy(fontFamily = family),
)

/**
 * A resolved catalog theme ready to overlay onto a Material 3 [ColorScheme], [Shapes] and
 * [Typography], together with its loaded font families and any active experiment/season arm.
 */
data class ResolvedLiveryTheme(
  val theme: ee.schimke.livery.client.LoadedTheme,
  val fonts: Map<String, androidx.compose.ui.text.font.FontFamily> = emptyMap(),
  val experiments: Map<String, String> = emptyMap(),
) {
  val bindings: Bindings get() = theme.bindings

  /** The pack's `theme.primary` colour, useful for seeding a Material 3 tonal palette. */
  val primaryColor: Color? get() = bindings.color(ThemeRoles.PRIMARY)

  /** True when this theme was selected by an active season or experiment arm. */
  val isFromExperiment: Boolean get() = experiments.isNotEmpty()

  fun applyTo(colorScheme: ColorScheme, surfaceIsCard: Boolean = false): ColorScheme =
    colorScheme.withLiveryTheme(bindings, surfaceIsCard = surfaceIsCard)

  fun applyTo(shapes: androidx.compose.material3.Shapes): androidx.compose.material3.Shapes =
    shapes.withLiveryTheme(bindings)

  fun applyTo(
    typography: androidx.compose.material3.Typography,
    fallbackHeadingFont: androidx.compose.ui.text.font.FontFamily? = null,
  ): androidx.compose.material3.Typography {
    val fromPack = typography.withLiveryTheme(bindings, fonts)
    val hasDisplayRole = (bindings.values[ThemeRoles.FONT_DISPLAY] as? NamedValue.Str)?.value?.isNotBlank() == true
    return if (!hasDisplayRole && fallbackHeadingFont != null) fromPack.withHeadingFont(fallbackHeadingFont) else fromPack
  }
}

/**
 * Resolved light and dark catalog themes kept together so a host app can derive a seed colour
 * (from [seedColor]) before entering its own Material theme and pick the active mode with [forMode].
 */
data class LiveryThemeState(
  val light: ResolvedLiveryTheme? = null,
  val dark: ResolvedLiveryTheme? = null,
) {
  /** The light pack's `theme.primary` (falling back to dark), for seeding a tonal palette. */
  val seedColor: Color? get() = light?.primaryColor ?: dark?.primaryColor

  /** True when either mode's theme was selected by an active season or experiment arm. */
  val isFromExperiment: Boolean get() = light?.isFromExperiment == true || dark?.isFromExperiment == true

  /** The resolved theme for [darkTheme]. */
  fun forMode(darkTheme: Boolean): ResolvedLiveryTheme? = if (darkTheme) dark else light
}

/** Count font loading and assignment against the current window. Discard a result that expired in flight. */
internal suspend fun <T> observeThemes(
  experiments: ee.schimke.livery.client.Experiments?,
  publish: (T) -> Unit,
  timeSource: kotlin.time.TimeSource = kotlin.time.TimeSource.Monotonic,
  resolve: suspend (ee.schimke.livery.client.ThemeArm?) -> T,
) {
  while (true) {
    val start = timeSource.markNow()
    val window = experiments?.nextThemeChangeDelayMs()
    val value = resolve(experiments?.themeFor())
    val remaining = window?.minus(start.elapsedNow().inWholeMilliseconds)
    if (remaining != null && remaining <= 0) {
      kotlinx.coroutines.yield()
      continue
    }
    publish(value)
    kotlinx.coroutines.delay(remaining ?: return)
  }
}

/**
 * Resolves the active Material 3 theme from [repository] and [resources] for [darkTheme]
 * (`"dark"` / `"light"`), observing [ee.schimke.livery.client.TemplateRepository.revision] and
 * reevaluating automatically at theme experiment/season schedule boundaries.
 */
@androidx.compose.runtime.Composable
fun rememberLiveryTheme(
  repository: ee.schimke.livery.client.TemplateRepository,
  resources: ee.schimke.livery.compose.LiveryResources,
  darkTheme: Boolean,
  experiments: ee.schimke.livery.client.Experiments? = null,
  facts: Map<String, String> = emptyMap(),
  themeId: String? = null,
): ResolvedLiveryTheme? {
  val mode = if (darkTheme) "dark" else "light"
  val revision by repository.revision.collectAsState()
  val initial = androidx.compose.runtime.remember(repository, resources, mode, facts, themeId, revision) {
    if (experiments != null && themeId == null) null
    else repository.resolveThemeNow(mode, theme = themeId, facts = facts)?.let { loaded ->
      ResolvedLiveryTheme(loaded, resources.fontFamiliesNow(loaded.assets))
    }
  }
  val state = androidx.compose.runtime.remember(repository, resources, mode, experiments, facts, themeId) {
    androidx.compose.runtime.mutableStateOf(initial)
  }
  androidx.compose.runtime.LaunchedEffect(repository, resources, mode, experiments, facts, themeId, revision) {
    observeThemes(experiments.takeIf { themeId == null }, { state.value = it }) { arm ->
      val loaded = repository.resolveTheme(mode, theme = themeId ?: arm?.theme, facts = facts)
      loaded?.let {
        val fonts = resources.fontFamilies(it.assets)
        val exp = if (arm != null) mapOf(arm.experiment to arm.arm) else emptyMap()
        ResolvedLiveryTheme(it, fonts, exp)
      }
    }
  }
  return state.value
}

/** [rememberLiveryTheme] backed by [host]'s repository and resources. */
@androidx.compose.runtime.Composable
fun rememberLiveryTheme(
  host: ee.schimke.livery.compose.LiveryHost,
  darkTheme: Boolean,
  experiments: ee.schimke.livery.client.Experiments? = null,
  facts: Map<String, String> = emptyMap(),
  themeId: String? = null,
): ResolvedLiveryTheme? = rememberLiveryTheme(
  repository = host.repository,
  resources = host.resources,
  darkTheme = darkTheme,
  experiments = experiments,
  facts = facts,
  themeId = themeId,
)

/**
 * Resolves both light and dark catalog themes together in one effect, observing
 * [ee.schimke.livery.client.TemplateRepository.revision] and theme experiment/season schedule
 * boundaries. Useful when a host app needs [LiveryThemeState.seedColor] before deciding dark mode.
 */
@androidx.compose.runtime.Composable
fun rememberLiveryThemeState(
  repository: ee.schimke.livery.client.TemplateRepository,
  resources: ee.schimke.livery.compose.LiveryResources,
  experiments: ee.schimke.livery.client.Experiments? = null,
  facts: Map<String, String> = emptyMap(),
  themeId: String? = null,
): LiveryThemeState {
  val revision by repository.revision.collectAsState()
  val initial = androidx.compose.runtime.remember(repository, resources, facts, themeId, revision) {
    if (experiments != null && themeId == null) LiveryThemeState()
    else LiveryThemeState(
      light = repository.resolveThemeNow("light", theme = themeId, facts = facts)?.let {
        ResolvedLiveryTheme(it, resources.fontFamiliesNow(it.assets))
      },
      dark = repository.resolveThemeNow("dark", theme = themeId, facts = facts)?.let {
        ResolvedLiveryTheme(it, resources.fontFamiliesNow(it.assets))
      },
    )
  }
  val state = androidx.compose.runtime.remember(repository, resources, experiments, facts, themeId) {
    androidx.compose.runtime.mutableStateOf(initial)
  }
  androidx.compose.runtime.LaunchedEffect(repository, resources, experiments, facts, themeId, revision) {
    observeThemes(experiments.takeIf { themeId == null }, { state.value = it }) { arm ->
      val chosen = themeId ?: arm?.theme
      val exp = if (arm != null) mapOf(arm.experiment to arm.arm) else emptyMap()
      val light = repository.resolveTheme("light", theme = chosen, facts = facts)?.let {
        ResolvedLiveryTheme(it, resources.fontFamilies(it.assets), exp)
      }
      val dark = repository.resolveTheme("dark", theme = chosen, facts = facts)?.let {
        ResolvedLiveryTheme(it, resources.fontFamilies(it.assets), exp)
      }
      LiveryThemeState(light = light, dark = dark)
    }
  }
  return state.value
}

/** [rememberLiveryThemeState] backed by [host]'s repository and resources. */
@androidx.compose.runtime.Composable
fun rememberLiveryThemeState(
  host: ee.schimke.livery.compose.LiveryHost,
  experiments: ee.schimke.livery.client.Experiments? = null,
  facts: Map<String, String> = emptyMap(),
  themeId: String? = null,
): LiveryThemeState = rememberLiveryThemeState(
  repository = host.repository,
  resources = host.resources,
  experiments = experiments,
  facts = facts,
  themeId = themeId,
)

/**
 * Applies [theme] over the current (or provided) Material 3 [colorScheme], [shapes], and
 * [typography]. Pass `applyColors = false` when user-selected dynamic wallpaper colours should win
 * while still applying the theme pack's shapes and typography.
 */
@androidx.compose.runtime.Composable
fun LiveryMaterialTheme(
  theme: ResolvedLiveryTheme?,
  colorScheme: ColorScheme = androidx.compose.material3.MaterialTheme.colorScheme,
  shapes: androidx.compose.material3.Shapes = androidx.compose.material3.MaterialTheme.shapes,
  typography: androidx.compose.material3.Typography = androidx.compose.material3.MaterialTheme.typography,
  applyColors: Boolean = true,
  surfaceIsCard: Boolean = false,
  fallbackHeadingFont: androidx.compose.ui.text.font.FontFamily? = null,
  content: @Composable () -> Unit,
) {
  val themedColors = androidx.compose.runtime.remember(colorScheme, theme, applyColors, surfaceIsCard) {
    if (applyColors && theme != null) theme.applyTo(colorScheme, surfaceIsCard = surfaceIsCard) else colorScheme
  }
  val themedShapes = androidx.compose.runtime.remember(shapes, theme) {
    theme?.applyTo(shapes) ?: shapes
  }
  val themedTypography = androidx.compose.runtime.remember(typography, theme, fallbackHeadingFont) {
    when {
      theme != null -> theme.applyTo(typography, fallbackHeadingFont = fallbackHeadingFont)
      fallbackHeadingFont != null -> typography.withHeadingFont(fallbackHeadingFont)
      else -> typography
    }
  }
  androidx.compose.material3.MaterialTheme(
    colorScheme = themedColors,
    shapes = themedShapes,
    typography = themedTypography,
    content = content,
  )
}

/**
 * Resolves the active Livery theme from [repository] and [resources] for [darkTheme] and wraps
 * [content] in a Material 3 theme overlaid with its colours, shapes, and typography.
 */
@androidx.compose.runtime.Composable
fun LiveryMaterialTheme(
  repository: ee.schimke.livery.client.TemplateRepository,
  resources: ee.schimke.livery.compose.LiveryResources,
  darkTheme: Boolean = androidx.compose.foundation.isSystemInDarkTheme(),
  experiments: ee.schimke.livery.client.Experiments? = null,
  facts: Map<String, String> = emptyMap(),
  themeId: String? = null,
  colorScheme: ColorScheme = androidx.compose.material3.MaterialTheme.colorScheme,
  shapes: androidx.compose.material3.Shapes = androidx.compose.material3.MaterialTheme.shapes,
  typography: androidx.compose.material3.Typography = androidx.compose.material3.MaterialTheme.typography,
  applyColors: Boolean = true,
  surfaceIsCard: Boolean = false,
  fallbackHeadingFont: androidx.compose.ui.text.font.FontFamily? = null,
  content: @Composable () -> Unit,
) {
  val resolved = rememberLiveryTheme(
    repository = repository,
    resources = resources,
    darkTheme = darkTheme,
    experiments = experiments,
    facts = facts,
    themeId = themeId,
  )
  LiveryMaterialTheme(
    theme = resolved,
    colorScheme = colorScheme,
    shapes = shapes,
    typography = typography,
    applyColors = applyColors,
    surfaceIsCard = surfaceIsCard,
    fallbackHeadingFont = fallbackHeadingFont,
    content = content,
  )
}

/** [LiveryMaterialTheme] backed by [host]'s repository and resources. */
@androidx.compose.runtime.Composable
fun LiveryMaterialTheme(
  host: ee.schimke.livery.compose.LiveryHost,
  darkTheme: Boolean = androidx.compose.foundation.isSystemInDarkTheme(),
  experiments: ee.schimke.livery.client.Experiments? = null,
  facts: Map<String, String> = emptyMap(),
  themeId: String? = null,
  colorScheme: ColorScheme = androidx.compose.material3.MaterialTheme.colorScheme,
  shapes: androidx.compose.material3.Shapes = androidx.compose.material3.MaterialTheme.shapes,
  typography: androidx.compose.material3.Typography = androidx.compose.material3.MaterialTheme.typography,
  applyColors: Boolean = true,
  surfaceIsCard: Boolean = false,
  fallbackHeadingFont: androidx.compose.ui.text.font.FontFamily? = null,
  content: @Composable () -> Unit,
) = LiveryMaterialTheme(
  repository = host.repository,
  resources = host.resources,
  darkTheme = darkTheme,
  experiments = experiments,
  facts = facts,
  themeId = themeId,
  colorScheme = colorScheme,
  shapes = shapes,
  typography = typography,
  applyColors = applyColors,
  surfaceIsCard = surfaceIsCard,
  fallbackHeadingFont = fallbackHeadingFont,
  content = content,
)
