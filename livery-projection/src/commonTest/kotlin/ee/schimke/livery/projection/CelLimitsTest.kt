package ee.schimke.livery.projection

import ee.schimke.livery.projection.cel.CelCompileResult
import ee.schimke.livery.projection.cel.CelEnvironment
import ee.schimke.livery.projection.cel.CelLimits
import ee.schimke.livery.projection.cel.CelResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A catalog's expressions run on the device over data from the network: each is bounded. */
class CelLimitsTest {
  private val env = CelEnvironment(setOf("value"))

  private fun eval(source: String, value: JsonObject = JsonObject(emptyMap())): CelResult =
    (env.compile(source) as CelCompileResult.Ok).program.eval(mapOf("value" to value))

  @Test
  fun deepNestingDoesNotCompile() {
    val source = "(".repeat(200) + "1" + ")".repeat(200)
    val r = env.compile(source)
    assertIs<CelCompileResult.Invalid>(r)
    assertTrue("nests deeper" in r.message, r.message)
  }

  @Test
  fun longSourceDoesNotCompile() {
    assertIs<CelCompileResult.Invalid>(env.compile("1 + ".repeat(2000) + "1"))
  }

  @Test
  fun nestedComprehensionsRunOutOfSteps() {
    val big = JsonObject(mapOf("l" to JsonArray(List(2000) { JsonPrimitive(it) })))
    val r = eval("value.l.map(x, value.l.map(y, x + y)).size()", big)
    assertIs<CelResult.Error>(r)
    assertTrue("steps" in r.message, r.message)
  }

  @Test
  fun stringsCantGrowPastTheLimit() {
    val small = CelEnvironment(setOf("value"), CelLimits(maxStringLength = 16))
    val r = (small.compile("'0123456789' + '0123456789'") as CelCompileResult.Ok).program.eval(emptyMap())
    assertIs<CelResult.Error>(r)
  }

  @Test
  fun replaceAndJoinStopBeforeTheyGrowPastTheLimit() {
    val small = CelEnvironment(setOf("value"), CelLimits(maxStringLength = 64))
    fun run(source: String) = (small.compile(source) as CelCompileResult.Ok).program.eval(emptyMap())
    // Each input is within the limit; the result would not be.
    assertIs<CelResult.Error>(run("'aaaaaaaaaaaaaaaaaaaa'.replace('a', 'bbbbbbbbbb')"))
    assertIs<CelResult.Error>(run("'aaaaaaaaaaaaaaaaaaaa'.replace('', 'bbbbbbbbbb')"))
    assertIs<CelResult.Error>(run("['0123456789', '0123456789', '0123456789'].join('01234567890123456789')"))
    assertEquals(CelResult.Ok(JsonPrimitive("ba")), run("'aa'.replace('a', 'b', 1)"))
  }

  @Test
  fun listsCantGrowPastTheLimit() {
    val small = CelEnvironment(setOf("value"), CelLimits(maxListSize = 3))
    val r = (small.compile("[1, 2] + [3, 4]") as CelCompileResult.Ok).program.eval(emptyMap())
    assertIs<CelResult.Error>(r)
  }

  @Test
  fun sharedValuesCantExpandPastTheLimit() {
    // Each map doubles what the result would write out while the list stays two long and each
    // step costs a handful of evaluation steps: 100 of them would be 2^100 elements as JSON.
    val doubling = "[1, 2]" + ".map(x, [x, x])".repeat(100)
    val r = eval(doubling)
    assertIs<CelResult.Error>(r)
    assertTrue("value larger" in r.message, r.message)
    // One long string repeated many times grows the same way without nesting.
    val text = "a".repeat(60_000)
    val wide = eval("value.items.map(i, value.text)", JsonObject(mapOf(
      "text" to JsonPrimitive(text),
      "items" to JsonArray(List(100) { JsonPrimitive(it) }),
    )))
    assertIs<CelResult.Error>(wide)
    // Within the limit the same shapes are fine.
    assertIs<CelResult.Ok>(eval("[1, 2]" + ".map(x, [x, x])".repeat(10)))
  }

  @Test
  fun anEmptyPatternReplacementCanFillTheLimitExactly() {
    val small = CelEnvironment(setOf("value"), CelLimits(maxStringLength = 7))
    fun run(source: String) = (small.compile(source) as CelCompileResult.Ok).program.eval(emptyMap())
    assertEquals(CelResult.Ok(JsonPrimitive("-a-b-c-")), run("'abc'.replace('', '-')"))
    assertIs<CelResult.Error>(run("'abcd'.replace('', '-')"))
  }

  @Test
  fun searchesStayLinearOnRepetitiveText() {
    // A naive search compares most of the needle at every position here: about 10^9 steps.
    val text = "a".repeat(65_000)
    val needle = "a".repeat(32_000) + "b"
    val value = JsonObject(mapOf("text" to JsonPrimitive(text), "needle" to JsonPrimitive(needle)))
    assertEquals(CelResult.Ok(JsonPrimitive(-1L)), eval("value.text.indexOf(value.needle)", value))
    assertEquals(CelResult.Ok(JsonPrimitive(-1L)), eval("value.text.lastIndexOf(value.needle)", value))
    assertEquals(CelResult.Ok(JsonPrimitive(false)), eval("value.text.contains(value.needle)", value))
    assertEquals(CelResult.Ok(JsonPrimitive(1L)), eval("value.text.split(value.needle).size()", value))
    assertEquals(CelResult.Ok(JsonPrimitive(65_000L)), eval("value.text.replace(value.needle, '').size()", value))
  }

  @Test
  fun deepInputFailsTheExpressionInsteadOfTheStack() {
    var deep: kotlinx.serialization.json.JsonElement = JsonPrimitive(1)
    repeat(100_000) { deep = JsonArray(listOf(deep)) }
    val r = eval("'Read'", JsonObject(mapOf("deep" to deep)))
    assertIs<CelResult.Error>(r)
    assertTrue("nests too deeply" in r.message, r.message)
    var shallow: kotlinx.serialization.json.JsonElement = JsonPrimitive(1)
    repeat(60) { shallow = JsonArray(listOf(shallow)) }
    assertEquals(CelResult.Ok(JsonPrimitive("Read")), eval("'Read'", JsonObject(mapOf("deep" to shallow))))
  }

  @Test
  fun largeMapsCompareInLinearTime() {
    val keys = (0 until 4096).map { "k$it" }
    val forward = JsonObject(keys.associateWith { JsonPrimitive(it) })
    val backward = JsonObject(keys.reversed().associateWith { JsonPrimitive(it) })
    val value = JsonObject(mapOf("a" to forward, "b" to backward, "items" to JsonArray(List(1000) { JsonPrimitive(it) })))
    assertEquals(CelResult.Ok(JsonPrimitive(true)), eval("value.items.all(i, value.a == value.b)", value))
  }

  @Test
  fun aComprehensionStopsOnceItsResultPassesTheSizeLimit() {
    // Each item makes a new 4 KiB string; the result would be 4 MiB, so it stops near 1 MiB.
    val small = CelEnvironment(setOf("value"), CelLimits(maxValueSize = 64 * 1024))
    val value = JsonObject(mapOf("text" to JsonPrimitive("a".repeat(4096)), "items" to JsonArray(List(1000) { JsonPrimitive(it) })))
    val program = (small.compile("value.items.map(i, value.text + string(i))") as CelCompileResult.Ok).program
    val r = program.eval(mapOf("value" to value))
    assertIs<CelResult.Error>(r)
    assertTrue("value larger" in r.message, r.message)
    // A result within the limit is unaffected.
    val fits = (small.compile("value.items.filter(i, i < 10).map(i, value.text + string(i)).size()") as CelCompileResult.Ok).program
    assertEquals(CelResult.Ok(JsonPrimitive(10L)), fits.eval(mapOf("value" to value)))
  }

  @Test
  fun inputReturnedAsIsIsHeldToTheSameLimits() {
    val small = CelEnvironment(setOf("value"), CelLimits(maxListSize = 3, maxValueSize = 64))
    fun run(source: String, value: JsonObject) = (small.compile(source) as CelCompileResult.Ok).program.eval(mapOf("value" to value))
    val long = JsonObject(mapOf("items" to JsonArray(List(4) { JsonPrimitive(it) })))
    assertIs<CelResult.Error>(run("value.items", long))
    assertIs<CelResult.Error>(run("value.?items", long))
    val big = JsonObject(mapOf("items" to JsonArray(listOf(JsonPrimitive("a".repeat(100))))))
    assertIs<CelResult.Error>(run("value.items", big))
    assertIs<CelResult.Ok>(run("value.items[0]", long))
  }

  @Test
  fun aProgramIsReusable() {
    val program = (env.compile("value.n * 2") as CelCompileResult.Ok).program
    repeat(3) { n ->
      assertEquals(CelResult.Ok(JsonPrimitive(n * 2L)), program.eval(mapOf("value" to JsonObject(mapOf("n" to JsonPrimitive(n))))))
    }
  }
}
