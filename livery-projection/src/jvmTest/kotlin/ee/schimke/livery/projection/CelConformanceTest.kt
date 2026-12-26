package ee.schimke.livery.projection

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.livery.projection.cel.CelCompileResult
import ee.schimke.livery.projection.cel.CelEnvironment
import ee.schimke.livery.projection.cel.CelResult
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * conformance/cel.json: Livery's CEL subset, case by case. The file is written by hand from CEL's
 * language definition, not from this implementation's answers, so the ports have one target.
 */
val CelConformanceTest by testSuite {
  val root = Json.parseToJsonElement(file.readText()).jsonObject
  val activation = mapOf("value" to root.getValue("value"), "context" to root.getValue("context"))
  val env = CelEnvironment(setOf("value", "context"))

  for (case in root.getValue("cases").jsonArray.map { it.jsonObject }) {
    val expr = case.getValue("expr").jsonPrimitive.content
    test(expr) {
      val compiled = env.compile(expr)
      if (case.flag("compileError")) {
        assertIs<CelCompileResult.Invalid>(compiled)
      } else {
        val program = assertIs<CelCompileResult.Ok>(compiled, "$compiled").program
        val got = program.eval(activation)
        when {
          case.flag("error") -> assertIs<CelResult.Error>(got)
          case.flag("none") -> assertEquals(CelResult.None, got)
          else -> assertEquals(case.getValue("result"), assertIs<CelResult.Ok>(got, "$got").value)
        }
      }
    }
  }
}

private val file by lazy { File(System.getProperty("user.dir")).resolve("../conformance/cel.json").canonicalFile }

private fun JsonObject.flag(name: String) = this[name]?.jsonPrimitive?.boolean == true
