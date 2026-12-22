package ee.schimke.livery.render.check

/**
 * Text that doesn't fit, drawn with the contract's examples: a "long" example at a field's
 * `maxLength` is the data a design promises to show.
 *
 * - **Clipped** (an [Severity.Error]): a text's box, or a parent's, is shorter or narrower than its
 *   lines, so a line shows in part or not at all, with no "…". No design means that.
 * - **Ellipsized** (a [Severity.Warning]): the text ran out of lines and ends in "…". A design may
 *   mean it (a card's title cut after two lines), or may cut what its screen is there to show (a
 *   session page's title): a reviewer decides.
 */
object TextFit : TemplateCheck {
  override val id = "text-fit"
  override val summary = "text cut off: clipped mid-line (error) or ended in … (warning)"

  override fun check(played: PlayedTemplate): List<Finding> = played.texts.mapNotNull { node ->
    val t = node.text ?: return@mapNotNull null
    if (t.text.isBlank() || !t.cut) return@mapNotNull null
    val lines = if (t.lines == 1) "1 line" else "${t.lines} lines"
    if (t.clipped) {
      Finding(id, Severity.Error, "\"${t.text.short()}\" is clipped: shows \"${t.shown.short()}\" of $lines, with no ellipsis", node)
    } else {
      Finding(id, Severity.Warning, "\"${t.text.short()}\" is cut to \"${t.shown.short()}\"", node)
    }
  }
}

/** A text as a finding quotes it: on one line, and no longer than one. */
internal fun String.short(): String = replace('\n', ' ').let { if (it.length > MAX_QUOTE) it.take(MAX_QUOTE - 1).trimEnd() + "…" else it }

private const val MAX_QUOTE = 80
