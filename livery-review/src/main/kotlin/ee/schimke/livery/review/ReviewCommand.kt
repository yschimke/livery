package ee.schimke.livery.review

import ee.schimke.livery.publisher.checkTrees
import ee.schimke.livery.publisher.CompatibilityCheck
import ee.schimke.livery.publisher.LiveryCommand
import ee.schimke.livery.render.check.TemplateChecks
import java.io.File

/** `livery review`: [CompatibilityCheck]'s report as markdown, with [ReviewPreviews]' pictures. */
class ReviewCommand : LiveryCommand {
  override val name: String = "review"

  override val usage: String = """
  livery review <src> --against <dir|git-rev> --previews <dir> [--image-base <url>] [--inspect] [--locales]
      [--size <w>x<h>] [--density <d>]  the check's markdown report with each changed design
      [--check <ids|all>]               drawn before and after with its contract's examples:
      [--animate <off|auto|always>]     PNGs in <dir>, cited as <url><file>; exits 1 when the
      [--animate-duration <ms>]         change isn't compatible. --check runs optional checks
      [--animate-fps <n>]               on what each changed design draws (${TemplateChecks.all.joinToString { it.id }})
      [--fail-on <none|new-errors>]     and reports them: in the markdown, every case in
      [--now <date|iso-instant>]        <dir>/checks.md and as data in <dir>/findings.json.
                                        They change the exit code only with --fail-on
                                        new-errors: 2 when a compatible change brings an error
                                        the base didn't have. A warning, or an error with no
                                        base to compare with, never does. A Wear widget is checked in every container a watch
                                        may give it, at 100% and 130% text; curved-edge:4 asks
                                        for 4 dp between content and a round container's edge.
                                        --locales adds each example's translations, those named
                                        long@ar or default@ja beside long and default, laid out
                                        right to left where the language is.
                                        --animate captures one looping GIF per animated design
"""

  override fun run(args: List<String>, env: Map<String, String>): Int {
    fun opt(name: String) = args.indexOf(name).takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
    fun fail(message: String): Int { System.err.println(message); return 64 }
    val src = File(args.firstOrNull()?.takeUnless { it.startsWith("--") } ?: return fail(usage))
    val against = opt("--against") ?: return fail(usage)
    val out = File(opt("--previews") ?: return fail(usage))
    val size = opt("--size")?.let { s ->
      val (w, h) = s.split('x').takeIf { it.size == 2 }?.map { it.toIntOrNull() } ?: return fail("--size is <w>x<h> in dp")
      (w ?: return fail("--size is <w>x<h> in dp")) to (h ?: return fail("--size is <w>x<h> in dp"))
    }
    val density = opt("--density")?.let { it.toFloatOrNull() ?: return fail("--density is a number") } ?: 2f
    val checks = if ("--check" in args) {
      runCatching { TemplateChecks.named(opt("--check") ?: return fail("--check is a list of checks: ${TemplateChecks.all.joinToString { it.id }}, or all")) }
        .getOrElse { return fail(it.message ?: "--check") }
    } else emptyList()
    val failOnNewErrors = when (val policy = if ("--fail-on" in args) opt("--fail-on").orEmpty() else "none") {
      "none" -> false
      "new-errors" -> if (checks.isEmpty()) return fail("--fail-on new-errors needs --check: it is about what the checks find") else true
      else -> return fail("--fail-on is none or new-errors (got '$policy')")
    }
    val animate = when (val mode = opt("--animate")?.lowercase()) {
      null, "off" -> ReviewPreviews.AnimateMode.Off
      "auto" -> ReviewPreviews.AnimateMode.Auto
      "always" -> ReviewPreviews.AnimateMode.Always
      else -> return fail("--animate is off, auto or always (got '$mode')")
    }
    val animateDurationMs = opt("--animate-duration")?.let { it.toLongOrNull()?.takeIf { d -> d > 0 } ?: return fail("--animate-duration is milliseconds") } ?: 2400L
    val animateFps = opt("--animate-fps")?.let { it.toIntOrNull()?.takeIf { f -> f in 1..30 } ?: return fail("--animate-fps is 1..30") } ?: 12
    val nowEpochMs = opt("--now")?.let { text ->
      runCatching { ee.schimke.livery.publisher.Seasons.instant(text) }.getOrElse { return fail("--now: ${it.message}") }
    }
    val comparison = CompatibilityCheck.checkTrees(src, against, inspect = "--inspect" in args, nowEpochMs = nowEpochMs)
    val reviewer = ReviewPreviews(
      out = out,
      imageBase = opt("--image-base").orEmpty(),
      size = size,
      density = density,
      checks = checks,
      locales = "--locales" in args,
      animate = animate,
      animateDurationMs = animateDurationMs,
      animateFps = animateFps,
    )
    val previews = if (comparison.after == null) emptyList() else reviewer.render(comparison)
    print(CompatibilityCheck.markdown(comparison.report, previews))
    print(themeSwatches(comparison, out, opt("--image-base").orEmpty()))
    if (checks.isEmpty()) return if (comparison.report.ok) 0 else 1
    val report = ReviewReport(checks, reviewer.findings, reviewer.unchecked, failOnNewErrors)
    print(report.markdown(opt("--image-base").orEmpty()))
    out.mkdirs()
    File(out, ReviewReport.FINDINGS).writeText(report.json() + "\n")
    File(out, ReviewReport.MATRIX).writeText(report.matrix())
    return if (!comparison.report.ok) 1 else if (failOnNewErrors && report.newErrors > 0) 2 else 0
  }
}
