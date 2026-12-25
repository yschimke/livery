package ee.schimke.livery.instantiate

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import okio.ByteString.Companion.toByteString
import okio.ByteString.Companion.encodeUtf8
import ee.schimke.livery.client.Bindings
import ee.schimke.livery.protocol.NamedValue
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Over a real values-free document (a tile reading `light.kitchen.state` and `.is_on`). */
val TemplateInstantiatorTest by testSuite(testConfig = TestConfig.testScope(isEnabled = false)) {
  test("the template reads its named values") {
    assertEquals(setOf("light.kitchen.is_on", "light.kitchen.state"), TemplateInstantiator.reads(tile))
  }

  test("every bound value is written in") {
    val values = Bindings(mapOf("light.kitchen.state" to NamedValue.Str("Brightly on"), "light.kitchen.is_on" to NamedValue.I(1)))
    val out = assertIs<InstantiateResult.Ok>(noImages.instantiate(tile, values, 100, 100)).bytes
    assertEquals(emptySet(), TemplateInstantiator.reads(out), "nothing left for a host to push")
    assertTrue(out.string(Charsets.ISO_8859_1).contains("Brightly on"))
  }

  test("unbound values stay named") {
    val out = assertIs<InstantiateResult.Ok>(noImages.instantiate(tile, Bindings(mapOf("light.kitchen.state" to NamedValue.Str("Off"))), 100, 100)).bytes
    assertEquals(setOf("light.kitchen.is_on"), TemplateInstantiator.reads(out))
  }

  test("the host budget is enforced") {
    assertIs<InstantiateResult.Failed>(noImages.instantiate(tile, Bindings.EMPTY, 100, 100, maxBytes = 100))
    Unit
  }

  test("bytes that are not a document fail cleanly") {
    assertIs<InstantiateResult.Failed>(noImages.instantiate("not a document".encodeUtf8(), Bindings.EMPTY, 1, 1))
    Unit
  }

  test("image urls resolve through the slots values") {
    val b = Bindings(mapOf("hero" to NamedValue.Image("https://cdn.example/a.png"), "title" to NamedValue.Str("x")))
    assertEquals("https://cdn.example/a.png", TemplateInstantiator.imageRef("livery:value/hero", b))
    assertNull(TemplateInstantiator.imageRef("livery:value/title", b), "not an image value")
    assertNull(TemplateInstantiator.imageRef("livery:value/missing", b))
    assertEquals("asset:" + "a".repeat(64), TemplateInstantiator.imageRef("asset:" + "a".repeat(64), b))
    assertNull(TemplateInstantiator.imageRef("file:///etc/passwd", b))
  }
}

private val tile by lazy { object {}.javaClass.getResource("/demo-tile.rc")!!.readBytes().toByteString() }

private val noImages = TemplateInstantiator { _, _, _ -> null }
