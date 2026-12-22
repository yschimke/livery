package ee.schimke.livery.render.check

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Something to look for in what a template drew, with its contract's examples, at the size it is
 * drawn at: a check reads a [PlayedTemplate] (every node, with each text as laid out) and says what
 * it found. Checks are optional and report only; a caller decides what, if anything, fails.
 *
 * A new check implements this and joins [TemplateChecks.all]; it is picked by its [id]
 * (`livery review --check <id>`, the review workflow's `checks`).
 */
interface TemplateCheck {
  /** Lower case words joined by `-`, for `--check`: `text-fit`. */
  val id: String

  /** One line on what it looks for, for `--help` and the report. */
  val summary: String

  /** Whether it reads [PlayedTemplate.images], which cost a render more for each image input, and one, and are empty otherwise. */
  val readsImages: Boolean get() = false

  fun check(played: PlayedTemplate): List<Finding>
}

/** Something a [TemplateCheck] found in one played template. */
@Serializable
data class Finding(
  /** The [TemplateCheck.id] that found it. */
  val check: String,
  val severity: Severity,
  /** What it is, for a reviewer: one line, naming the text or node it is about. */
  val message: String,
  /** The node it is about, when it is about one. */
  val node: PlayedNode? = null,
)

@Serializable
enum class Severity {
  /** Worth a look: it may be what the design means (a title cut after its lines). */
  @SerialName("warning") Warning,

  /** Not something a design means (a line cut in half): fix the template or its contract. */
  @SerialName("error") Error,
}

/** The checks there are, by [TemplateCheck.id]. */
object TemplateChecks {
  val all: List<TemplateCheck> = listOf(TextFit, CurvedEdge(), MissingGlyphs)

  /**
   * The checks [ids] names, comma separated (`text-fit`, or `all`); empty for none. `curved-edge:4`
   * is [CurvedEdge] with 4 dp of clearance, and stands in for the plain one beside `all`. An id no
   * check has is an [IllegalArgumentException] naming the ones there are.
   */
  fun named(ids: String): List<TemplateCheck> =
    ids.split(',').map { it.trim() }.filter { it.isNotEmpty() }.flatMap { id ->
      if (id == "all") all
      else listOf(configured(id) ?: all.firstOrNull { it.id == id } ?: throw IllegalArgumentException("no check '$id': ${all.joinToString { it.id }}"))
    }.let { named -> named.filter { it !in all || named.none { other -> other.id == it.id && other !in all } } }.distinct()

  /** A check given a setting after its id: only [CurvedEdge] takes one. */
  private fun configured(id: String): TemplateCheck? {
    if (!id.startsWith("${CurvedEdge.ID}:")) return null
    val clearance = id.substringAfter(':').toFloatOrNull()?.takeIf { it in 0f..100f }
      ?: throw IllegalArgumentException("'$id': ${CurvedEdge.ID}'s clearance is a number of dp, as ${CurvedEdge.ID}:4")
    return CurvedEdge(clearance)
  }

  /** Every finding of [checks] in [played]. */
  fun run(checks: List<TemplateCheck>, played: PlayedTemplate): List<Finding> = checks.flatMap { it.check(played) }
}
