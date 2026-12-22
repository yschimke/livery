package ee.schimke.livery.render.check

import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle as SkFontStyle
import org.jetbrains.skia.Typeface

/**
 * Text drawn as empty boxes: a character neither the design's font nor any font of this machine's
 * has ([Severity.Error]). It says nothing of fit; [TextFit] says nothing of this.
 *
 * It is about the machine that draws: a phone or watch has fonts for the scripts of the languages
 * it offers, so a finding on a machine without them (a CI runner has few) calls for installing
 * the fonts there (Noto) before it calls for a change to the design.
 */
object MissingGlyphs : TemplateCheck {
  override val id = "missing-glyphs"
  override val summary = "characters no font on this machine has, drawn as empty boxes (error)"

  override fun check(played: PlayedTemplate): List<Finding> = played.texts.mapNotNull { node ->
    val t = node.text ?: return@mapNotNull null
    if (t.missingGlyphs.isEmpty()) return@mapNotNull null
    val named = t.missingGlyphs.take(MAX_NAMED).joinToString(" ") { "$it (U+%04X)".format(it.codePointAt(0)) }
    val more = (t.missingGlyphs.size - MAX_NAMED).takeIf { it > 0 }?.let { " and $it more" }.orEmpty()
    Finding(id, Severity.Error, "\"${t.text.short()}\" has characters no font here can draw: $named$more", node)
  }

  private const val MAX_NAMED = 5
}

/** The characters of [text], each once, that neither its own font nor the system's fallback has. */
internal fun missingGlyphs(text: String, layout: TextLayoutResult): List<String> {
  val style = layout.layoutInput.style
  val weight = style.fontWeight ?: FontWeight.Normal
  val slant = style.fontStyle ?: FontStyle.Normal
  val own = runCatching { layout.layoutInput.fontFamilyResolver.resolve(style.fontFamily, weight, slant).value }.getOrNull()
  val typefaces = listOfNotNull(own as? Typeface)
  val skStyle = if (slant == FontStyle.Italic) SkFontStyle.ITALIC else SkFontStyle.NORMAL
  return text.codePoints().toArray().distinct().filter { it.isDrawn() }.filter { c ->
    typefaces.none { it.getUTF32Glyph(c).toInt() != 0 } && FontMgr.default.matchFamilyStyleCharacter(null, skStyle, null, c) == null
  }.map { String(Character.toChars(it)) }
}

/** Whether a font has to have it: not a space, a control or format character, or one that only changes another. */
private fun Int.isDrawn(): Boolean = when (Character.getType(this).toByte()) {
  Character.CONTROL, Character.FORMAT, Character.SPACE_SEPARATOR, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR, Character.SURROGATE -> false
  else -> this !in 0xFE00..0xFE0F && this !in 0xE0100..0xE01EF
}
