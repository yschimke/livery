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
  fun aProgramIsReusable() {
    val program = (env.compile("value.n * 2") as CelCompileResult.Ok).program
    repeat(3) { n ->
      assertEquals(CelResult.Ok(JsonPrimitive(n * 2L)), program.eval(mapOf("value" to JsonObject(mapOf("n" to JsonPrimitive(n))))))
    }
  }
}
