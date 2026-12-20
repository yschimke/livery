package ee.schimke.livery.publisher

import ee.schimke.livery.protocol.Arm
import ee.schimke.livery.protocol.Conditions
import ee.schimke.livery.protocol.Design
import ee.schimke.livery.protocol.Experiment
import ee.schimke.livery.protocol.InstallPolicy
import kotlinx.serialization.Serializable

/**
 * A seasonal variant, `seasons/<any>.json` in a catalog source tree: while it runs, every slot of
 * a contract it names draws its design instead of the usual one, for everyone the [conditions]
 * match.
 *
 * ```
 * { "id": "winter_2026", "start": "2026-12-01", "end": "2027-01-07",
 *   "designs": { "cadence/headphone-controls@1": "headphone-winter" } }
 * ```
 *
 * A season is a source-tree convenience: the publisher writes it into the manifest as an
 * experiment with one arm ([ARM]) at full allocation (PROTOCOL.md §8.1), so any client that draws
 * design arms draws seasons, and analytics see it as `exp_<id>`. Seasons come before the
 * catalog's own experiments, so a season replaces a design under test while it runs.
 *
 * Its designs are `Always` (downloaded with the catalog, so the day it starts needs no network) and
 * not automatic (`"automatic": false`), so nothing but the season draws them; a catalog with one
 * requires protocol level 6.
 *
 * [start] (inclusive) and [end] (exclusive) are a date (`2026-12-01`, midnight UTC) or an instant
 * with its offset (`2026-12-01T00:00:00+13:00`).
 */
@Serializable
data class Season(
  val id: String,
  val start: String,
  val end: String,
  /** Contract (`id@major`) → the single design its slots draw while the season runs. */
  val designs: Map<String, String> = emptyMap(),
  /**
   * Contract (`id@major`) → the design variant (`winter`) its slots prefer while the season runs,
   * preserving per-audience selection and falling back to `default` where an audience has none.
   */
  val variants: Map<String, String> = emptyMap(),
  /** Optional theme pack id or group (`"halloween"`) active for the host app while the season runs. */
  val theme: String? = null,
  val conditions: Conditions = Conditions(),
  val description: String? = null,
)

object Seasons {
  /** The one arm of a season's experiment: everyone the conditions match is in it. */
  const val ARM: String = "on"

  /** Epoch ms of a season's [Season.start] or [Season.end]. */
  @OptIn(kotlin.time.ExperimentalTime::class)
  fun instant(text: String): Long = (date(text) ?: runCatching { kotlin.time.Instant.parse(text).toEpochMilliseconds() }.getOrNull())
    ?: run { throw IllegalArgumentException("'$text' is neither a date (2026-12-01) nor an instant with an offset (2026-12-01T00:00:00Z)") }

  /** Epoch ms of midnight UTC on a calendar date `YYYY-MM-DD`, or null when [text] isn't a real one. */
  private fun date(text: String): Long? {
    val m = DATE.matchEntire(text) ?: return null
    val (y, mo, d) = m.destructured.toList().map { it.toInt() }
    val leap = (y % 4 == 0 && y % 100 != 0) || y % 400 == 0
    val days = intArrayOf(31, if (leap) 29 else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
    if (mo !in 1..12 || d !in 1..days[mo - 1]) return null
    // Days from 1970-01-01 to y-mo-d in the proleptic Gregorian calendar (Hinnant's days_from_civil).
    val yy = if (mo <= 2) y - 1 else y
    val era = (if (yy >= 0) yy else yy - 399) / 400
    val yoe = yy - era * 400
    val doy = (153 * (if (mo > 2) mo - 3 else mo + 9) + 2) / 5 + d - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return (era * 146097L + doe - 719468) * 86_400_000L
  }

  private val DATE = Regex("""(\d{4})-(\d{2})-(\d{2})""")

  fun experiment(s: Season): Experiment = Experiment(
    id = s.id,
    arms = listOf(Arm(ARM, 1, s.designs, s.variants, s.theme)),
    startEpochMs = instant(s.start),
    endEpochMs = instant(s.end),
    conditions = s.conditions,
    allocationBasisPoints = 10_000,
  )

  /**
   * Problems with [seasons] over [designs] and [themes]: dates, designs, variants, themes, two
   * seasons over one contract or theme at once, and seasonal entries that automatic selection could
   * pick outside the season.
   */
  fun problems(
    seasons: List<Season>,
    designs: List<Design>,
    themes: List<ee.schimke.livery.protocol.ThemePack> = emptyList(),
  ): List<String> = buildList {
    val ranges = mutableListOf<Triple<Season, Long, Long>>()
    for (s in seasons) {
      val start = runCatching { instant(s.start) }.onFailure { add("season ${s.id}: start ${it.message}") }.getOrNull()
      val end = runCatching { instant(s.end) }.onFailure { add("season ${s.id}: end ${it.message}") }.getOrNull()
      if (start != null && end != null) {
        if (end <= start) add("season ${s.id}: ends (${s.end}) before it starts (${s.start})") else ranges += Triple(s, start, end)
      }
      if (s.designs.isEmpty() && s.variants.isEmpty() && s.theme.isNullOrBlank()) {
        add("season ${s.id}: names no design, variant or theme")
      }
      val both = s.designs.keys.intersect(s.variants.keys)
      if (both.isNotEmpty()) add("season ${s.id}: names both a design and a variant for ${both.sorted()}")
      for ((ref, designId) in s.designs) {
        val d = designs.firstOrNull { it.id == designId }
        when {
          d == null -> add("season ${s.id}: unknown design $designId")
          d.contract != ref -> add("season ${s.id}: design $designId is for ${d.contract}, not $ref")
          // Automatic selection never picks a design nobody installed, so it would show to no one.
          d.install != InstallPolicy.Always -> add("season ${s.id}: design $designId is ${d.install}; a season's design must be Always, or it shows only to people who installed it")
          // Out of season nothing may pick it: automatic selection skips a design that isn't
          // automatic, whatever fits, so only the season's arm draws it.
          d.automatic -> add("season ${s.id}: design $designId is automatic, so it would show outside the season too; set \"automatic\": false on it")
        }
      }
      for ((ref, variant) in s.variants) {
        val matching = designs.filter { it.contract == ref && it.variant == variant && !it.revoked }
        if (matching.isEmpty()) {
          add("season ${s.id}: no design for $ref has variant '$variant'")
        } else {
          for (d in matching) {
            if (d.install != InstallPolicy.Always) {
              add("season ${s.id}: design ${d.id} (variant '$variant') is ${d.install}; a season's design must be Always, or it shows only to people who installed it")
            }
            if (d.automatic) {
              add("season ${s.id}: design ${d.id} (variant '$variant') is automatic, so it would show outside the season too; set \"automatic\": false on it")
            }
          }
        }
      }
      s.theme?.let { themeRef ->
        val matching = themes.filter { it.id == themeRef || it.group == themeRef }
        if (matching.isEmpty()) {
          add("season ${s.id}: unknown theme '$themeRef'")
        } else {
          for (t in matching) {
            if (t.automatic) {
              add("season ${s.id}: theme ${t.id} is automatic, so it would apply outside the season too; set \"automatic\": false on it")
            }
          }
        }
      }
    }
    // Two seasons over one contract or theme at once would leave which draws to manifest order.
    for ((i, a) in ranges.withIndex()) for (b in ranges.drop(i + 1)) {
      if (a.second < b.third && b.second < a.third) {
        val aContracts = a.first.designs.keys + a.first.variants.keys
        val bContracts = b.first.designs.keys + b.first.variants.keys
        val shared = aContracts.intersect(bContracts)
        if (shared.isNotEmpty()) {
          add("seasons ${a.first.id} and ${b.first.id} overlap for ${shared.sorted()}")
        }
        if (a.first.theme != null && b.first.theme != null) {
          add("seasons ${a.first.id} and ${b.first.id} overlap for theme")
        }
      }
    }
  }
}
