package ee.schimke.livery.review

import ee.schimke.livery.render.PreviewCase
import ee.schimke.livery.render.check.Finding
import ee.schimke.livery.render.check.Severity
import ee.schimke.livery.render.check.TemplateCheck
import kotlin.math.roundToInt

/** What a [TemplateCheck] found in a changed design drawn with one of its contract's examples. */
data class ReviewFinding(
  val design: String,
  val example: String,
  val finding: Finding,
  /** The design drew it before the change too: not this change's doing. */
  val before: Boolean,
  /** The host's container it was found in; null for the design's own picture. */
  val case: PreviewCase? = null,
) {
  /** Where it was found, for a reader: `galaxy-216dp at 130% text`; empty for the design's own picture. */
  val where: String get() = case?.let(::where).orEmpty()

  companion object {
    /** [c]'s container and any text size but the usual, for a reader. */
    internal fun where(c: PreviewCase): String =
      c.frame.orEmpty() + if (c.fontScale == 1f) "" else " at ${(c.fontScale * 100).roundToInt()}% text"

    /**
     * The review's Checks section: what [checks] found in the changed designs, new ones first, or
     * that they found nothing, and the cases they couldn't look at ([unchecked]). A text or
     * image found in several containers is one row that names them, in the words of the first. Report only: a finding never makes the change
     * incompatible.
     */
    fun markdown(checks: List<TemplateCheck>, findings: List<ReviewFinding>, unchecked: List<UncheckedCase> = emptyList()): String = buildString {
      append(found(checks, findings))
      if (unchecked.isEmpty()) return@buildString
      appendLine()
      appendLine("**Not checked**: ${unchecked.size} case${if (unchecked.size == 1) "" else "s"} couldn't be drawn, so nothing above speaks for ${if (unchecked.size == 1) "it" else "them"}.")
      appendLine()
      unchecked.groupBy { listOf(it.design, it.example, it.side, it.message) }.values.forEach { same ->
        val u = same.first()
        val where = same.map { it.where }.filter { it.isNotEmpty() }.distinct()
        appendLine("- `${u.design}` ${u.example}, ${u.side} the change${if (where.isEmpty()) "" else " (${where.joinToString(", ")})"}: ${u.message.replace("\n", " ")}")
      }
    }

    private fun found(checks: List<TemplateCheck>, findings: List<ReviewFinding>): String = buildString {
      appendLine()
      val ids = checks.joinToString { "`${it.id}`" }
      if (findings.isEmpty()) {
        appendLine("**Checks** ($ids): nothing found in the changed designs.")
        return@buildString
      }
      fun count(severity: Severity, word: String) = findings.count { it.finding.severity == severity }.let { n ->
        if (n == 0) null else "$n $word${if (n == 1) "" else "s"}"
      }
      val new = findings.count { !it.before }
      appendLine("**Checks** ($ids): ${listOfNotNull(count(Severity.Error, "error"), count(Severity.Warning, "warning")).joinToString(", ")}" +
        "${if (new < findings.size) ", ${findings.size - new} already there before this change" else ""}. Report only: they don't block the merge.")
      appendLine()
      appendLine("| Design | Example | | Found |")
      appendLine("|---|---|---|---|")
      val sorted = findings.sortedWith(compareBy({ it.before }, { it.finding.severity != Severity.Error }, { it.design }, { it.example }))
      sorted.groupBy { listOf(it.before, it.finding.severity, it.design, it.example, it.finding.check, it.finding.node?.text?.text ?: it.finding.message) }.values.forEach { same ->
        val f = same.first()
        val where = same.map { it.where }.filter { it.isNotEmpty() }.distinct()
        val mark = if (f.finding.severity == Severity.Error) "error" else "warning"
        val note = if (f.before) " (before too)" else ""
        appendLine("| `${f.design}` | ${f.example.cell()} | $mark$note | ${f.finding.check}: ${f.finding.message.cell()}${if (where.isEmpty()) "" else " (${where.joinToString(", ")})"} |")
      }
      appendLine()
      appendLine("_" + checks.joinToString(" · ") { "`${it.id}`: ${it.summary}" } + "_")
    }

    private fun String.cell() = replace("|", "\\|").replace("\n", " ")
  }
}

/** A case the checks couldn't look at: it didn't draw, or its example doesn't bind. */
data class UncheckedCase(
  val design: String,
  val example: String,
  /** `before` or `after`, the side of the change it is on. */
  val side: String,
  val message: String,
  /** The host's container it is for; null when no case could be made of the example at all. */
  val case: PreviewCase? = null,
) {
  val where: String get() = case?.let(ReviewFinding::where).orEmpty()
}
