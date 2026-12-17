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
  livery review <src> --against <dir|git-rev> --previews <dir> [--image-base <url>] [--inspect]
      [--size <w>x<h>] [--density <d>]  the check's markdown report with each changed design
      [--check <ids|all>]               drawn before and after with its contract's examples:
                                        PNGs in <dir>, cited as <url><file>; exits 1 when the
                                        change isn't compatible. --check runs optional checks
                                        on what each changed design draws (${TemplateChecks.all.joinToString { it.id }})
                                        and reports them; they never change the exit code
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
    val comparison = CompatibilityCheck.checkTrees(src, against, inspect = "--inspect" in args)
    val reviewer = ReviewPreviews(out, opt("--image-base").orEmpty(), size, density, checks = checks)
    val previews = if (comparison.after == null) emptyList() else reviewer.render(comparison)
    print(CompatibilityCheck.markdown(comparison.report, previews))
    if (checks.isNotEmpty()) print(ReviewFinding.markdown(checks, reviewer.findings))
    return if (comparison.report.ok) 0 else 1
  }
}
