package ee.schimke.livery.review

import ee.schimke.livery.protocol.NamedValue
import ee.schimke.livery.protocol.ThemePack
import ee.schimke.livery.publisher.CompatibilityCheck
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/** Show declared colours side by side, without inventing a host's defaults for omitted roles. */
internal fun themeSwatches(comparison: CompatibilityCheck.Comparison, out: File, imageBase: String): String = buildString {
  val before = comparison.before?.manifest?.themes.orEmpty().associateBy { it.id }
  val after = comparison.after?.manifest?.themes.orEmpty().associateBy { it.id }
  for ((index, change) in comparison.report.themes.withIndex()) {
    val packs = listOf(before[change.id], after[change.id])
    val roles = packs.filterNotNull().flatMap { pack ->
      pack.values.filterValues { it is NamedValue.Color }.keys
    }.distinct().sorted()
    for ((page, keys) in roles.chunked(32).withIndex()) {
      val image = palette(packs, keys)
      out.mkdirs()
      val name = "theme-$index-$page.png"
      ImageIO.write(image, "png", File(out, name))
      appendLine()
      appendLine("![Theme ${change.id} before and after]($imageBase$name)")
    }
  }
}

private fun palette(packs: List<ThemePack?>, keys: List<String>): BufferedImage {
  val image = BufferedImage(680, 54 + keys.size * 40, BufferedImage.TYPE_INT_RGB)
  val g = image.createGraphics()
  try {
    g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
    g.color = Color.WHITE
    g.fillRect(0, 0, image.width, image.height)
    g.color = Color(0x273142)
    g.font = Font("SansSerif", Font.BOLD, 15)
    g.drawString("Colour role", 16, 28)
    for ((column, pack) in packs.withIndex()) {
      val label = if (column == 0) "Before" else "After"
      g.drawString(label + (pack?.let { " · ${it.mode}" } ?: ""), 280 + column * 196, 28)
    }
    for ((row, key) in keys.withIndex()) {
      val y = 42 + row * 40
      g.color = Color(0x273142)
      g.font = Font("SansSerif", Font.PLAIN, 14)
      g.drawString(key.removePrefix("theme.").take(30), 16, y + 20)
      g.font = Font("Monospaced", Font.PLAIN, 14)
      for ((column, pack) in packs.withIndex()) {
        val x = 280 + column * 196
        val argb = (pack?.values?.get(key) as? NamedValue.Color)?.argb
        if (argb != null) {
          g.color = Color(argb.toInt(), true)
          g.fillRoundRect(x, y, 68, 28, 8, 8)
          g.color = Color(0xABAFB6)
          g.drawRoundRect(x, y, 68, 28, 8, 8)
        }
        g.color = Color(0x273142)
        g.drawString(argb?.let { "#%08X".format(it.toInt()) } ?: "—", x + 80, y + 19)
      }
    }
  } finally {
    g.dispose()
  }
  return image
}
