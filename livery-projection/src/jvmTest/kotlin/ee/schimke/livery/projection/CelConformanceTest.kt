package ee.schimke.livery.projection

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.livery.projection.cel.CelCompileResult
import ee.schimke.livery.projection.cel.CelEnvironment
import ee.schimke.livery.projection.cel.CelResult
import java.io.File
import kotlin.test.fail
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
  test("every case") {
    val root = Json.parseToJsonElement(file.readText()).jsonObject
    val activation = mapOf("value" to root.getValue("value"), "context" to root.getValue("context"))
    val env = CelEnvironment(setOf("value", "context"))
    val failures = mutableListOf<String>()
    for (case in root.getValue("cases").jsonArray.map { it.jsonObject }) {
      val expr = case.getValue("expr").jsonPrimitive.content
      val compiled = env.compile(expr)
      if (case.flag("compileError")) {
        if (compiled is CelCompileResult.Ok) failures += "$expr: compiled, expected a compile error"
        continue
      }
      val program = (compiled as? CelCompileResult.Ok)?.program ?: run {
        failures += "$expr: ${(compiled as CelCompileResult.Invalid).message}"
        null
      } ?: continue
      val got = program.eval(activation)
      when {
        case.flag("error") -> if (got !is CelResult.Error) failures += "$expr: $got, expected an error"
        case.flag("none") -> if (got != CelResult.None) failures += "$expr: $got, expected none"
        else -> {
          val want = case.getValue("result")
          if (got !is CelResult.Ok || got.value != want) failures += "$expr: $got, expected $want"
        }
      }
    }
    if (failures.isNotEmpty()) fail(failures.joinToString("\n", prefix = "${failures.size} case(s) failed:\n"))
  }
}

private val file by lazy { File(System.getProperty("user.dir")).resolve("../conformance/cel.json").canonicalFile }

private fun JsonObject.flag(name: String) = this[name]?.jsonPrimitive?.boolean == true
