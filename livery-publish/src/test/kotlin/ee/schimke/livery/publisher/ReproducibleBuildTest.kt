package ee.schimke.livery.publisher

import de.infix.testBalloon.framework.core.testSuite
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * A catalog build is reproducible: one source tree, built twice at one `SOURCE_DATE_EPOCH`, writes
 * the same files byte for byte — the blobs always (they are the captured `.rc` bytes, content
 * addressed), and the manifest once its clock is fixed.
 */
val ReproducibleBuildTest by testSuite {
  test("two builds at one source date epoch are identical") {
    val clock = buildClock("1700000000")
    val first = CatalogBuilder(now = clock).build(sample, Layout.Static)
    Thread.sleep(5)
    val second = CatalogBuilder(now = clock).build(sample, Layout.Static)
    assertEquals(first.manifestBytes, second.manifestBytes)
    assertEquals(first.files.keys, second.files.keys)
    first.files.forEach { (path, bytes) -> assertEquals(bytes, second.files[path], path) }
    assertEquals(1_700_000_000_000, first.manifest.serial)
    assertEquals(1_700_000_000_000, first.manifest.generatedAtEpochMs)
  }

  test("without source date epoch the clock is the wall clock") {
    val before = System.currentTimeMillis()
    val now = buildClock(null)()
    assert(now >= before)
    assertEquals(buildClock("")().let { it >= before }, true)
  }

  test("a malformed source date epoch is an error") {
    assertFailsWith<IllegalArgumentException> { buildClock("yesterday") }
  }
}

private val sample by lazy { File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }).canonicalFile }
