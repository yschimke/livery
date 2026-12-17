package ee.schimke.livery.review

import ee.schimke.livery.render.check.Finding
import ee.schimke.livery.render.check.Severity
import ee.schimke.livery.render.check.TemplateCheck

/** What a [TemplateCheck] found in a changed design drawn with one of its contract's examples. */
data class ReviewFinding(
  val design: String,
  val example: String,
  val finding: Finding,
  /** The design drew it before the change too: not this change's doing. */
  val before: Boolean,
) {
  companion object {
    /**
     * The review's Checks section: what [checks] found in the changed designs, new ones first, or
     * that they found nothing. Report only: a finding never makes the change incompatible.
     */
    fun markdown(checks: List<TemplateCheck>, findings: List<ReviewFinding>): String = buildString {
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
      findings.sortedWith(compareBy({ it.before }, { it.finding.severity != Severity.Error }, { it.design }, { it.example })).forEach { f ->
        val mark = if (f.finding.severity == Severity.Error) "error" else "warning"
        val note = if (f.before) " (before too)" else ""
        appendLine("| `${f.design}` | ${f.example.cell()} | $mark$note | ${f.finding.check}: ${f.finding.message.cell()} |")
      }
      appendLine()
      appendLine("_" + checks.joinToString(" · ") { "`${it.id}`: ${it.summary}" } + "_")
    }

    private fun String.cell() = replace("|", "\\|").replace("\n", " ")
  }
}
