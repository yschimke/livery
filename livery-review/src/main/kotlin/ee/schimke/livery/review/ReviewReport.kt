package ee.schimke.livery.review

import ee.schimke.livery.render.check.PlayedBox
import ee.schimke.livery.render.check.Severity
import ee.schimke.livery.render.check.TemplateCheck
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What a review's [checks] found, said three ways: [markdown] for the pull request's comment, one
 * row per issue; [matrix] for every case; and [json] for other tools.
 */
class ReviewReport(
  private val checks: List<TemplateCheck>,
  findings: List<ReviewFinding>,
  private val unchecked: List<UncheckedCase> = emptyList(),
  /** Whether [newErrors] fail the review; the report says which it is. */
  private val failOnNewErrors: Boolean = false,
) {
  private val findings = findings.sortedWith(compareBy({ ORDER.indexOf(it.status) }, { it.finding.severity != Severity.Error }, { it.design }, { it.example }))

  /**
   * The errors this change brings: those a check found and the cases that no longer draw. Not a
   * warning (an ellipsis a design may mean), nor anything with no baseline to call it new against.
   */
  val newErrors: Int =
    findings.count { it.status == FindingStatus.New && it.finding.severity == Severity.Error } + unchecked.count { it.status == FindingStatus.New }

  /** The review's Checks section. [imageBase] prefixes the files it cites. */
  fun markdown(imageBase: String = ""): String = buildString {
    appendLine()
    val ids = checks.joinToString { "`${it.id}`" }
    val policy = when {
      !failOnNewErrors -> "Report only: they don't block the merge."
      newErrors > 0 -> "**New errors fail this review.**"
      else -> "Only new errors fail this review, and there are none."
    }
    if (findings.isEmpty()) {
      appendLine("**Checks** ($ids): nothing found in the changed designs.")
    } else {
      appendLine("**Checks** ($ids): ${counts()}. $policy")
      val issues = ReviewFinding.issues(findings.filter { it.status != FindingStatus.Resolved })
      if (issues.isNotEmpty()) {
        appendLine()
        appendLine("| Design | Example | | Found | |")
        appendLine("|---|---|---|---|---|")
        issues.take(MAX_ISSUES).forEach { same ->
          val f = same.first()
          val others = same.map { it.case.id }.distinct().size - 1
          val more = if (others > 0) ", and ${plural(others, "more case")}" else ""
          val picture = f.images?.let { it.marked ?: it.after }?.let { "<img src=\"$imageBase$it\" width=\"160\">" }.orEmpty()
          appendLine("| `${f.design}` | ${f.example.cell()} | ${label(f.status, f.finding.severity)} | ${f.finding.check}: ${f.finding.message.cell()}${place(f.where)}$more | $picture |")
        }
      }
      appendLine()
      val rest = if (issues.size > MAX_ISSUES) "${plural(issues.size - MAX_ISSUES, "more issue")}, and every" else "Every"
      appendLine("$rest case: [$MATRIX]($imageBase$MATRIX)")
      appendLine()
      appendLine("_" + checks.joinToString(" · ") { "`${it.id}`: ${it.summary}" } + "_")
    }
    if (unchecked.isNotEmpty()) {
      appendLine()
      val new = unchecked.count { it.status == FindingStatus.New }
      val newly = if (new == 0) "" else " ${if (new == unchecked.size) "The change brings ${if (new == 1) "this" else "these"}" else "The change brings $new of these"}${if (failOnNewErrors) ", which fails this review" else ""}."
      appendLine("**Not checked**: ${plural(unchecked.size, "case")} couldn't be drawn, so nothing above speaks for ${if (unchecked.size == 1) "it" else "them"}.$newly")
      appendLine()
      val groups = unchecked.sortedBy { ORDER.indexOf(it.status) }.groupBy { listOf(it.design, it.example, it.side, it.status, it.message) }.values
      groups.take(MAX_ISSUES).forEach { same ->
        val u = same.first()
        val where = same.map { it.where }.filter { it.isNotEmpty() }.distinct().joinToString(", ")
        appendLine("- `${u.design}` ${u.example}, ${u.side} the change${if (u.status == FindingStatus.Existing) " and before it" else ""}${place(where)}: ${u.message.replace("\n", " ")}")
      }
      if (groups.size > MAX_ISSUES) appendLine("- and ${groups.size - MAX_ISSUES} more, in [$MATRIX]($imageBase$MATRIX)")
    }
  }

  /** Every finding in every case, resolved ones too, with links to the pictures beside it. */
  fun matrix(): String = buildString {
    appendLine("# Checks, case by case")
    appendLine()
    appendLine("${checks.joinToString { "`${it.id}`" }}: ${counts().ifEmpty { "nothing found" }}. Bounds are left, top, right, bottom in dp.")
    appendLine()
    appendLine("| | Case | dp | Found | Bounds | Pictures |")
    appendLine("|---|---|---|---|---|---|")
    fun row(status: FindingStatus, severity: Severity, c: ReviewCase, found: String, bounds: PlayedBox?, images: FindingImages?) {
      val at = bounds?.let { b -> listOf(b.left, b.top, b.right, b.bottom).joinToString(", ") { "%.1f".format(java.util.Locale.ROOT, it) } }.orEmpty()
      val links = listOfNotNull(images?.before?.let { "[before]($it)" }, images?.after?.let { "[after]($it)" }, images?.marked?.let { "[marked]($it)" })
      appendLine("| ${label(status, severity)} | `${c.id.cell()}` | ${c.widthDp}×${c.heightDp} | ${found.cell()} | $at | ${links.joinToString(" · ")} |")
    }
    unchecked.sortedBy { ORDER.indexOf(it.status) }.forEach { row(it.status, Severity.Error, it.case, "$RENDER: ${it.message}", null, it.images) }
    findings.forEach { row(it.status, it.finding.severity, it.case, "${it.finding.check}: ${it.finding.message}", it.bounds(), it.images) }
  }

  /** [ReviewFindings], as `findings.json` holds it. */
  fun json(): String = JSON.encodeToString(
    ReviewFindings.serializer(),
    ReviewFindings(
      checks = checks.map { it.id },
      newErrors = newErrors,
      findings = unchecked.map { ReviewFindings.Item(RENDER, Severity.Error, it.status, it.message, it.case, images = it.images) } +
        findings.map { ReviewFindings.Item(it.finding.check, it.finding.severity, it.status, it.finding.message, it.case, it.bounds(), it.finding.node?.text?.text, it.images) },
    ),
  )

  private fun ReviewFinding.bounds() = finding.node?.let { PlayedBox(it.left, it.top, it.right, it.bottom) }

  private fun counts(): String {
    fun n(status: FindingStatus, severity: Severity) = findings.count { it.status == status && it.finding.severity == severity }
    return listOf(Severity.Error to "error", Severity.Warning to "warning").flatMap { (severity, word) ->
      listOf(
        n(FindingStatus.New, severity).let { it to plural(it, "new $word") },
        n(FindingStatus.Unbaselined, severity).let { it to "${plural(it, word)} with no baseline" },
        n(FindingStatus.Existing, severity).let { it to "${plural(it, word)} already there before this change" },
        n(FindingStatus.Resolved, severity).let { it to "${plural(it, word)} resolved" },
      )
    }.filter { it.first > 0 }.joinToString(", ") { it.second }
  }

  private fun label(status: FindingStatus, severity: Severity): String {
    val word = if (severity == Severity.Error) "error" else "warning"
    return when (status) {
      FindingStatus.New -> "new $word"
      FindingStatus.Existing -> "$word (before too)"
      FindingStatus.Resolved -> "$word (resolved)"
      FindingStatus.Unbaselined -> "$word (no baseline)"
    }
  }

  private fun place(where: String) = if (where.isEmpty()) "" else " ($where)"
  private fun plural(n: Int, what: String) = "$n $what${if (n == 1) "" else "s"}"
  private fun String.cell() = replace("|", "\\|").replace("\n", " ")

  companion object {
    /** Every case, as markdown, beside the pictures. */
    const val MATRIX: String = "checks.md"

    /** [ReviewFindings], beside the pictures. */
    const val FINDINGS: String = "findings.json"

    /** The [ReviewFindings.Item.check] of a case that couldn't be drawn. */
    const val RENDER: String = "render"

    private const val MAX_ISSUES = 10
    private val ORDER = listOf(FindingStatus.New, FindingStatus.Unbaselined, FindingStatus.Existing, FindingStatus.Resolved)
    private val JSON = Json { prettyPrint = true; encodeDefaults = true; explicitNulls = false }
  }
}

/** `findings.json`: a review's findings for other tools. A field added later has a default. */
@Serializable
data class ReviewFindings(
  val schema: String = "livery/review-findings/v1",
  /** The checks that ran, by id. */
  val checks: List<String>,
  /** How many findings are new errors: what `--fail-on new-errors` fails for. */
  val newErrors: Int,
  val findings: List<Item>,
) {
  @Serializable
  data class Item(
    /** The check's id, or `render` for a case that couldn't be drawn. */
    val check: String,
    val severity: Severity,
    val status: FindingStatus,
    val message: String,
    val case: ReviewCase,
    /** Where in the case, in dp from its top left. */
    val bounds: PlayedBox? = null,
    /** The text it is about, whole. */
    val text: String? = null,
    /** Files beside this one. */
    val images: FindingImages? = null,
  )
}
