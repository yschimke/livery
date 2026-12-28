package ee.schimke.livery.instantiate

import de.infix.testBalloon.framework.core.testSuite
import okio.ByteString.Companion.toByteString
import ee.schimke.composeai.rcplayer.protocol.RcBitmapData
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcNamedVariable
import ee.schimke.composeai.rcplayer.protocol.RcSkip
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.composeai.rcplayer.protocol.RcWireWriter
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.InputSpec
import ee.schimke.livery.protocol.ListSpec
import ee.schimke.livery.protocol.ValueType
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

val TemplateInspectorTest by testSuite {
  test("reads named values and actions") {
    val f = TemplateInspector.facts(tile)!!
    assertEquals(setOf("light.kitchen.state", "light.kitchen.is_on"), f.reads)
    assertEquals(setOf("ha"), f.emits)
    assertNull(TemplateInspector.facts(byteArrayOf(1, 2, 3).toByteString()))
  }

  for ((name, guard, unread) in listOf(
    // The player is at API level 8 of the experimental profile, which isn't the vendors' (bit 4).
    Triple("for other players is a problem", RcSkip(RcSkip.IF_PROFILE_EXCLUDES, 0x4, 0), true),
    Triple("that this player reads is not", RcSkip(RcSkip.IF_API_LESS_THAN, 8, 0), false),
  )) {
    test("a guarded part $name") {
      val d = RcDocumentCodec.decode(tile.toByteArray(), RcWireLimits())
      val whole = RcDocumentCodec.encode(d)
      val head = RcDocumentCodec.encode(d.copy(operations = emptyList())).size
      // Everything after the header is guarded.
      val writer = RcWireWriter()
      RcDocumentCodec.encodeOperation(writer, guard.copy(skipLength = whole.size - head))
      val bytes = (whole.copyOf(head) + writer.toByteArray() + whole.copyOfRange(head, whole.size)).toByteString()
      assertEquals(listOf(if (unread) whole.size - head else 0), TemplateInspector.guardedBytes(bytes))
      val problems = TemplateInspector.problems(bytes, listOf("light.kitchen.state", "light.kitchen.is_on"), listOf("ha"))
      assertEquals(if (unread) listOf("has ${whole.size - head} bytes of operations for other players, which this version of Livery can't read or check") else emptyList(), problems)
    }
  }

  test("a document without guards has no guarded bytes") {
    assertEquals(emptyList(), TemplateInspector.guardedBytes(tile))
    assertNull(TemplateInspector.guardedBytes(byteArrayOf(1, 2, 3).toByteString()))
  }

  test("a data bound image is a read") {
    val d = RcDocumentCodec.decode(tile.toByteArray(), RcWireLimits())
    val url = "livery:value/hero".encodeToByteArray()
    val withImage = d.copy(operations = listOf(RcBitmapData(9000, 1, 1, 0, RcBitmapData.ENCODING_URL, url)) + d.operations)
    val bytes = RcDocumentCodec.encode(withImage).toByteString()
    assertTrue("hero" in TemplateInspector.facts(bytes)!!.declaredReads)
    val problems = TemplateInspector.problems(bytes, listOf("light.kitchen.state", "light.kitchen.is_on"), listOf("ha"))
    assertEquals(listOf("reads [hero] that its sidecar doesn't declare"), problems)
  }

  test("types come from the document") {
    val f = TemplateInspector.facts(tile)!!
    val right = Contract("ha/tile", 1, inputs = mapOf("light.kitchen.state" to InputSpec(ValueType.String), "light.kitchen.is_on" to InputSpec(ValueType.Bool)))
    assertEquals(emptyList(), TemplateInspector.typeProblems(tile, right))
    val wrong = right.copy(inputs = right.inputs + ("light.kitchen.state" to InputSpec(ValueType.Float)))
    assertEquals(listOf("reads 'light.kitchen.state' as a string, but ha/tile@1 declares float"), TemplateInspector.typeProblems(tile, wrong))
  }

  test("a list count is an int") {
    // Rename the tile's string value to a list's count: the binder always writes an int there.
    val d = RcDocumentCodec.decode(tile.toByteArray(), RcWireLimits())
    val withCount = RcDocumentCodec.encode(d.copy(operations = d.operations.map {
      if (it is RcNamedVariable && it.name == "USER:light.kitchen.state") it.copy(name = "USER:light.kitchen.count") else it
    })).toByteString()
    val c = Contract("ha/tile", 1, lists = mapOf("light.kitchen" to ListSpec(emptyMap(), max = 2)))
    assertEquals(listOf("reads 'light.kitchen.count' as a string, but ha/tile@1 declares int"), TemplateInspector.typeProblems(withCount, c))
  }

  test("a data bound image must be an image") {
    val d = RcDocumentCodec.decode(tile.toByteArray(), RcWireLimits())
    val bytes = RcDocumentCodec.encode(d.copy(operations = listOf(RcBitmapData(9000, 1, 1, 0, RcBitmapData.ENCODING_URL, "livery:value/hero".encodeToByteArray())) + d.operations)).toByteString()
    val c = Contract("ha/tile", 1, inputs = mapOf("hero" to InputSpec(ValueType.String)))
    assertEquals(listOf("reads 'hero' as an image, but ha/tile@1 declares string"), TemplateInspector.typeProblems(bytes, c))
    assertEquals(emptyList(), TemplateInspector.typeProblems(bytes, c.copy(inputs = mapOf("hero" to InputSpec(ValueType.Image)))))
  }

  test("a value used as both a string and an image conflicts") {
    // The tile's string `light.kitchen.state` also drawn as a data-bound image.
    val d = RcDocumentCodec.decode(tile.toByteArray(), RcWireLimits())
    val bytes = RcDocumentCodec.encode(d.copy(operations = listOf(RcBitmapData(9000, 1, 1, 0, RcBitmapData.ENCODING_URL, "livery:value/light.kitchen.state".encodeToByteArray())) + d.operations)).toByteString()
    assertEquals(setOf(RcNamedVariable.STRING_TYPE, RcNamedVariable.IMAGE_TYPE), TemplateInspector.facts(bytes)!!.types.getValue("light.kitchen.state"))
    val asString = Contract("ha/tile", 1, inputs = mapOf("light.kitchen.state" to InputSpec(ValueType.String)))
    assertEquals(listOf("reads 'light.kitchen.state' as an image, but ha/tile@1 declares string"), TemplateInspector.typeProblems(bytes, asString))
  }
}

private val tile by lazy { object {}.javaClass.getResource("/demo-tile.rc")!!.readBytes().toByteString() }
