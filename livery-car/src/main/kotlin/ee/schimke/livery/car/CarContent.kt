package ee.schimke.livery.car

import ee.schimke.livery.client.ActionGate
import ee.schimke.livery.client.BindResult
import ee.schimke.livery.client.ContractBinder
import ee.schimke.livery.projection.cel.CelCompileResult
import ee.schimke.livery.projection.cel.CelEnvironment
import ee.schimke.livery.projection.cel.CelResult
import ee.schimke.livery.protocol.Contract
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** What a car screen shows, before any car library is involved: [CarBinder] makes it. */
@ExperimentalLiveryCar
data class CarContent(val layoutId: String, val title: String, val sections: List<Section>) {
  data class Section(val style: CarSection.Style, val heading: String?, val items: List<Item>)

  data class Item(val title: String, val text: String?, val image: String?, val tap: CarTap?)
}

/** A tap on an item: a contract action whose arguments passed [ActionGate]. */
@ExperimentalLiveryCar
data class CarTap(val action: String, val args: Map<String, String> = emptyMap())

@ExperimentalLiveryCar
sealed interface CarResult {
  /** [problems] says why any layout before the one used was passed over. */
  data class Ok(val content: CarContent, val problems: List<String> = emptyList()) : CarResult

  /** No layout fits: the app shows its own screen. */
  data class Failed(val problems: List<String>) : CarResult
}

/** Fills [CarLayout]s with a contract's data. Pure, so a layout can be checked off the car. */
@ExperimentalLiveryCar
object CarBinder {
  private val screen = CelEnvironment(setOf("value", "context"))
  private val entry = CelEnvironment(setOf("value", "context", "item", "index"))
  private val none = JsonObject(emptyMap())

  /**
   * [data] in the first of [layouts] that fits it whole. Put a fetched layout before the app's own:
   * one that is for another contract, doesn't compile, fails on this data or emits an action the
   * contract doesn't declare is passed over, never half drawn.
   */
  fun bind(layouts: List<CarLayout>, contract: Contract, data: JsonObject, context: JsonObject = none): CarResult {
    (ContractBinder.bind(contract, data) as? BindResult.Invalid)?.let { invalid ->
      return CarResult.Failed(invalid.problems.map { "${it.name}: ${it.message}" })
    }
    val problems = mutableListOf<String>()
    for (layout in layouts) {
      try {
        return CarResult.Ok(content(layout, contract, data, context), problems)
      } catch (e: Unusable) {
        problems += "${layout.id}: ${e.message}"
      }
    }
    return CarResult.Failed(problems.ifEmpty { listOf("no layout") })
  }

  private class Unusable(message: String) : Exception(message)

  private fun content(layout: CarLayout, contract: Contract, data: JsonObject, context: JsonObject): CarContent {
    if (layout.contract != contract.ref) throw Unusable("is for ${layout.contract}, not ${contract.ref}")
    if (layout.sections.isEmpty()) throw Unusable("has no sections")
    val scope = mapOf("value" to data, "context" to context)
    val title = screen.text("title", layout.title, scope)?.ifEmpty { null } ?: throw Unusable("title: no value")
    val sections = layout.sections.mapIndexed { n, section ->
      val at = "sections[$n]"
      val entries = when (val each = section.each) {
        null -> listOf(none)
        else -> screen.eval("$at.each", each, scope).let {
          if (it == null) emptyList() else it as? JsonArray ?: throw Unusable("$at.each: not a list")
        }
      }
      val items = entries.mapIndexedNotNull { index, item ->
        item(at, section, contract, scope + mapOf("item" to item, "index" to JsonPrimitive(index)))
      }
      CarContent.Section(section.style, section.heading?.let { screen.text("$at.heading", it, scope) }?.ifEmpty { null }, items)
    }
    return CarContent(layout.id, title, sections)
  }

  /** The item for one entry, or null when [CarSection.when] leaves it out. */
  private fun item(at: String, section: CarSection, contract: Contract, scope: Map<String, JsonElement>): CarContent.Item? {
    section.`when`?.let {
      val keep = entry.eval("$at.when", it, scope) ?: return null
      if (!((keep as? JsonPrimitive)?.booleanOrNull ?: throw Unusable("$at.when: not a bool"))) return null
    }
    val spec = section.item
    val tap = spec.tap?.let { tap ->
      val args = tap.args.mapNotNull { (name, cel) -> entry.text("$at.item.tap.$name", cel, scope)?.let { name to it } }.toMap()
      val check = ActionGate.check(contract, tap.action, args)
      check.problem?.let { throw Unusable("$at.item.tap ${tap.action}: $it") }
      CarTap(tap.action, check.args)
    }
    return CarContent.Item(
      title = entry.text("$at.item.title", spec.title, scope)?.ifEmpty { null } ?: throw Unusable("$at.item.title: no value"),
      text = spec.text?.let { entry.text("$at.item.text", it, scope) }?.ifEmpty { null },
      image = spec.image?.let { entry.text("$at.item.image", it, scope) }?.ifEmpty { null },
      tap = tap,
    )
  }

  private fun CelEnvironment.text(at: String, source: String, scope: Map<String, JsonElement>): String? =
    eval(at, source, scope)?.let { value ->
      (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw Unusable("$at: not a string")
    }

  private fun CelEnvironment.eval(at: String, source: String, scope: Map<String, JsonElement>): JsonElement? {
    val program = when (val compiled = compile(source)) {
      is CelCompileResult.Invalid -> throw Unusable("$at: ${compiled.message}")
      is CelCompileResult.Ok -> compiled.program
    }
    return when (val result = program.eval(scope)) {
      is CelResult.Ok -> result.value
      CelResult.None -> null
      is CelResult.Error -> throw Unusable("$at: ${result.message}")
    }
  }
}
