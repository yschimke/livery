package ee.schimke.livery.review

import ee.schimke.livery.protocol.NamedValue
import ee.schimke.livery.render.CatalogPreviews
import ee.schimke.livery.render.PreviewCase
import ee.schimke.livery.render.check.Finding
import ee.schimke.livery.render.check.Severity
import ee.schimke.livery.render.check.TemplateCheck
import ee.schimke.composeai.rcwidget.RcWearContainer
import kotlin.math.roundToInt
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** How something found relates to the change: whether the same case, drawn from the base, has it too. */
@Serializable
enum class FindingStatus {
  /** Only after the change: the base drew this case without it, or has no such case. */
  @SerialName("new") New,

  /** On both sides: not this change's doing. */
  @SerialName("existing") Existing,

  /** Only before the change: the change mends it. */
  @SerialName("resolved") Resolved,

  /**
   * After the change, with nothing to compare it with: there is no base catalog, or the base's
   * side of this case couldn't be drawn. It may be old or new, so it never fails a review.
   */
  @SerialName("unbaselined") Unbaselined,
}

/** One picture the checks looked at, the same one on both sides of the change. */
@Serializable
data class ReviewCase(
  /** Unique in the review: the design, template, example, and any mode, container and text size. */
  val id: String,
  val design: String,
  val template: String,
  val example: String,
  val widthDp: Int,
  val heightDp: Int,
  val mode: String? = null,
  /** The host's container it was drawn in; null for the design's own picture. */
  val frame: String? = null,
  val fontScale: Float = 1f,
  /** The container's corner radius, drawn on the marked picture. */
  @Transient internal val cornerRadiusDp: Float = 0f,
) {
  /** Its container and any text size but the usual, for a reader: `galaxy-216dp at 130% text`; empty for the design's own picture. */
  val where: String get() = frame.orEmpty() + if (fontScale == 1f) "" else " at ${(fontScale * 100).roundToInt()}% text"

  internal companion object {
    fun of(c: PreviewCase) = ReviewCase(
      CatalogPreviews.id(c), c.design, c.template, c.example, c.widthDp, c.heightDp, c.mode, c.frame, c.fontScale,
      (c.values[RcWearContainer.CORNER_RADIUS] as? NamedValue.F)?.value ?: 0f,
    )
  }
}

/** The files, beside the report, that show an error: its case on each side, and where in it. */
@Serializable
data class FindingImages(
  val before: String? = null,
  val after: String? = null,
  /** The part of [after] around the finding, with its bounds and any container's edge drawn on. */
  val marked: String? = null,
)

/** What a [TemplateCheck] found in a changed design drawn with one of its contract's examples. */
data class ReviewFinding(
  val case: ReviewCase,
  val finding: Finding,
  val status: FindingStatus,
  /** Pictures of it, for an error the change's side has ([ReviewPreviews] draws a limited number). */
  val images: FindingImages? = null,
) {
  val design: String get() = case.design
  val example: String get() = case.example
  val where: String get() = case.where

  /** The design drew it before the change too: not this change's doing. */
  val before: Boolean get() = status == FindingStatus.Existing

  /** What it shares with others of its issue, any one of which is enough: its node of its template, and its text (or words, with none). */
  private val issueKeys: List<Any>
    get() {
      val kind = listOf(status, finding.severity, case.design, finding.check)
      return listOfNotNull(finding.node?.componentId?.let { listOf(kind, case.template, it) }, listOf(kind, finding.node?.text?.text ?: finding.message))
    }

  internal companion object {
    /** [findings] by what there is to fix: one node cuts each example's text, and one text is cut in each row and template that shows it. */
    fun issues(findings: List<ReviewFinding>): List<List<ReviewFinding>> {
      val issues = mutableListOf<Pair<MutableSet<Any>, MutableList<ReviewFinding>>>()
      findings.forEach { f ->
        val keys = f.issueKeys
        val same = issues.filter { (known, _) -> keys.any { it in known } }
        val into = same.firstOrNull() ?: (mutableSetOf<Any>() to mutableListOf<ReviewFinding>()).also { issues += it }
        same.drop(1).forEach { into.first.addAll(it.first); into.second.addAll(it.second); issues.remove(it) }
        into.first.addAll(keys)
        into.second.add(f)
      }
      return issues.map { it.second }
    }
  }
}

/** A case the checks couldn't look at: it didn't draw, or its example doesn't bind. */
data class UncheckedCase(
  val case: ReviewCase,
  /** `before` or `after`, the side of the change it is on (`after` when it is on both). */
  val side: String,
  val message: String,
  val status: FindingStatus,
  /** The case as the base drew it, when only the change's side fails. */
  val images: FindingImages? = null,
) {
  val design: String get() = case.design
  val example: String get() = case.example
  val where: String get() = case.where
}
