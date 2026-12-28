package ee.schimke.livery.publisher

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.composeai.rcplayer.protocol.RcAnimationSpec
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcSkip
import ee.schimke.composeai.rcplayer.protocol.RcWireWriter
import java.io.File
import java.nio.file.Files
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import okio.ByteString.Companion.toByteString

/**
 * The catalog build's template processors: by default a template animates only what its author asked to animate
 * ([TemplateProcessor.WithoutDefaultAnimations]); `defaultAnimations: true`, in `catalog.json` or a sidecar, or no
 * processors at all, publishes the `.rc` exactly as it is in the tree.
 */
val TemplateProcessorTest by testSuite {
  test("by default only what the author asked for animates") {
    assertTrue(animationSpecs(pollSource).isEmpty(), "the sample asks for no animation")
    val specs = animationSpecs(published(tree()))
    assertTrue(specs.isNotEmpty(), "no component was given a disabled spec")
    assertTrue(specs.none { it.isEnabled })
  }

  test("a catalog can keep the default animations") {
    val src = tree { File(it, "catalog.json").let { f -> f.writeText(f.readText().trimEnd().removeSuffix("}").trimEnd() + ",\n  \"defaultAnimations\": true\n}\n") } }
    assertContentEquals(pollSource, published(src))
  }

  test("a template can keep the default animations") {
    val src = tree { File(it, "designs/poll-card/in-app.json").let { f -> f.writeText(f.readText().trimEnd().removeSuffix("}").trimEnd() + ",\n  \"defaultAnimations\": true\n}\n") } }
    assertContentEquals(pollSource, published(src))
    // Only that template: another design in the same catalog still has its default animations removed.
    val other = CatalogBuilder(now = { 0 }).build(src, Layout.Static, serial = 1).let { out ->
      val entry = out.manifest.templates.single { it.designId == "banner-classic" && it.target.surface == "in-app" }
      out.files.getValue("blobs/${entry.sha256}.rc").toByteArray()
    }
    assertFalse(animationSpecs(other).isEmpty())
  }

  for ((name, guard) in listOf(
    "for other players" to RcSkip(RcSkip.IF_PROFILE_EXCLUDES, 0x4, 0),
    "that this player reads" to RcSkip(RcSkip.IF_API_LESS_THAN, 8, 0),
  )) {
    test("a template with a part $name is published whole") {
      // One more operation at the end, behind the guard.
      val part = RcWireWriter().also { RcDocumentCodec.encodeOperation(it, RcDocumentCodec.decode(pollSource).operations.first()) }.toByteArray()
      val skip = RcWireWriter().also { RcDocumentCodec.encodeOperation(it, guard.copy(skipLength = part.size)) }.toByteArray()
      val guarded = pollSource + skip + part
      assertContentEquals(guarded, TemplateProcessor.withoutDefaultAnimations(guarded.toByteString()).toByteArray())
    }
  }

  test("a builder with no processors publishes the trees bytes") {
    assertContentEquals(pollSource, published(tree(), CatalogBuilder(now = { 0 }, processors = emptyList())))
  }
}

private val sample by lazy { File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }).canonicalFile }

private fun tree(edit: (File) -> Unit = {}): File = Files.createTempDirectory("processors").toFile().also { src ->
  sample.copyRecursively(src)
  edit(src)
}

private val pollSource get() = File(sample, "designs/poll-card/in-app.rc").readBytes()

/** The bytes the catalog built from [src] publishes for poll-card's in-app template. */
private fun published(src: File, builder: CatalogBuilder = CatalogBuilder(now = { 0 })): ByteArray {
  val out = builder.build(src, Layout.Static, serial = 1)
  val entry = out.manifest.templates.single { it.designId == "poll-card" && it.target.surface == "in-app" }
  return out.files.getValue("blobs/${entry.sha256}.rc").toByteArray().also {
    assertEquals(entry.sha256, okio.ByteString.of(*it).sha256().hex(), "the manifest names the published bytes")
  }
}

private fun animationSpecs(bytes: ByteArray) = RcDocumentCodec.decode(bytes).operations.filterIsInstance<RcAnimationSpec>()
