package ee.schimke.livery.publisher

import ee.schimke.livery.protocol.Manifest
import ee.schimke.livery.protocol.NamedValue
import ee.schimke.livery.protocol.ThemePack
import kotlin.math.pow
import kotlin.math.roundToInt

/** Compare resolved packs so replacing a font file also surfaces in review. */
internal fun themeReports(
  old: Manifest?,
  new: Manifest,
  warnings: MutableList<String>,
): List<CompatibilityCheck.RuleReport> {
  val before = old?.themes.orEmpty().associateBy { it.id }
  val after = new.themes.associateBy { it.id }
  val changed = (before.keys + after.keys).filter { before[it] != after[it] }.sorted()
  val groups = changed.flatMap { listOfNotNull(before[it]?.group, after[it]?.group) }.distinct()
  for (group in groups) {
    val modes = new.themes.filter { it.group == group }.map { it.mode }.toSet()
    if (modes.size == 1) warnings += "theme group $group has only a ${modes.single()} pack"
  }
  return changed.map { id ->
    val a = before[id]
    val b = after[id]
    val status = when {
      a == null -> "added"
      b == null -> "removed"
      else -> "changed"
    }
    val changes = buildList {
      fun field(name: String, from: Any?, to: Any?) {
        if (from != to) add("$name: ${from ?: "—"} → ${to ?: "—"}")
      }
      field("title", a?.title, b?.title)
      field("mode", a?.mode, b?.mode)
      field("group", a?.group, b?.group)
      field("automatic", a?.automatic, b?.automatic)
      field("audience", a?.audience.orEmpty(), b?.audience.orEmpty())
      field("fonts", a?.fonts.orEmpty(), b?.fonts.orEmpty())
      field("assets", a?.assets.orEmpty(), b?.assets.orEmpty())
      field("previews", a?.previews.orEmpty(), b?.previews.orEmpty())
      for (key in (a?.values.orEmpty().keys + b?.values.orEmpty().keys).sorted()) {
        field(key, a?.values?.get(key).display(), b?.values?.get(key).display())
      }
      if (b != null) {
        val builtIns = setOf("default", "mono", "monospace", "sans", "sans-serif", "serif", "cursive")
        for (family in b.fonts) {
          if (family.lowercase() !in builtIns && b.assets.none { new.asset(it)?.font?.family.equals(family, true) }) {
            warnings += "theme $id: no catalog font for $family, check host fallback"
          }
        }
        for ((pair, ratio) in b.contrast()) {
          val label = "$pair contrast ${(ratio * 100).roundToInt() / 100.0}:1"
          add(label)
          if (ratio < 4.5) warnings += "theme $id: $label is below 4.5:1 for normal text"
        }
      }
    }
    CompatibilityCheck.RuleReport(id, "theme", status, changes)
  }
}

private fun NamedValue?.display(): String? = when (this) {
  is NamedValue.Color -> "#" + (argb and 0xffffffffL).toString(16).uppercase().padStart(8, '0')
  is NamedValue.Str -> value
  null -> null
  else -> toString()
}

// Only opaque pairs declared by the pack have a known contrast without the host's base scheme.
private fun ThemePack.contrast(): Map<String, Double> = buildMap {
  fun luminance(role: String): Double? {
    val color = (this@contrast.values["theme.$role"] as? NamedValue.Color)?.argb ?: return null
    if (color ushr 24 != 255L) return null
    fun channel(shift: Int): Double {
      val c = ((color shr shift) and 255L) / 255.0
      return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
  }
  for (key in this@contrast.values.keys.sorted()) {
    if (!key.startsWith("theme.on")) continue
    val foreground = key.removePrefix("theme.")
    val background = foreground.removePrefix("on").replaceFirstChar { it.lowercase() }
    val a = luminance(foreground) ?: continue
    val b = luminance(background) ?: continue
    put("$foreground/$background", (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05))
  }
}
