package ee.schimke.livery.client

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.livery.protocol.ActionSpec
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.InputSpec
import ee.schimke.livery.protocol.ListSpec
import ee.schimke.livery.protocol.NamedValue
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import ee.schimke.livery.protocol.ValueType
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val EvolutionTest by testSuite {
  test("same contract has no changes") {
    assertEquals(emptyList(), ContractEvolution.compare(v1, v1))
  }

  test("optional additions marked with since are minor") {
    val v2 = v1.copy(
      minor = 2,
      inputs = v1.inputs + ("subtitle" to InputSpec(ValueType.String, since = 2)),
      lists = v1.lists + ("chips" to ListSpec(mapOf("text" to InputSpec(ValueType.String, required = true)), max = 2, since = 2)),
      actions = v1.actions + ("share" to ActionSpec("share", since = 2)),
    )
    assertEquals(emptyList(), breaking(v2))
    assertEquals(listOf("subtitle", "lists.chips", "actions.share"), compatible(v2))
    assertEquals(emptyList(), ContractEvolution.problems(v2))
  }

  test("an addition without since breaks old apps") {
    assertEquals(listOf("subtitle"), breaking(v1.copy(minor = 2, inputs = v1.inputs + ("subtitle" to InputSpec(ValueType.String)))))
    assertEquals(listOf("actions.share"), breaking(v1.copy(minor = 2, actions = v1.actions + ("share" to ActionSpec("share")))))
  }

  test("required additions removals and type changes need a major") {
    assertEquals(listOf("subtitle"), breaking(v1.copy(minor = 2, inputs = v1.inputs + ("subtitle" to InputSpec(ValueType.String, required = true, since = 2)))))
    assertEquals(listOf("count"), breaking(v1.copy(inputs = v1.inputs - "count")))
    assertEquals(listOf("count"), breaking(v1.copy(inputs = v1.inputs + ("count" to InputSpec(ValueType.Float, min = 0.0, max = 10.0)))))
    assertEquals(listOf("count"), breaking(v1.copy(inputs = v1.inputs + ("count" to InputSpec(ValueType.Int, required = true, min = 0.0, max = 10.0)))))
    assertEquals(listOf("actions.open"), breaking(v1.copy(actions = mapOf("open" to ActionSpec("open-url")))))
    assertEquals(listOf("lists.rows.label"), breaking(v1.copy(lists = mapOf("rows" to ListSpec(mapOf("label" to InputSpec(ValueType.Int)), max = 3)))))
  }

  test("tightening breaks producers and loosening does not") {
    val tighter = v1.copy(inputs = v1.inputs + ("title" to InputSpec(ValueType.String, required = true, maxLength = 10)))
    assertEquals(listOf("title"), breaking(tighter))
    val looser = v1.copy(minor = 2, inputs = v1.inputs + ("count" to InputSpec(ValueType.Int, min = -5.0)))
    assertEquals(emptyList(), breaking(looser))
    assertEquals(listOf("count", "count"), compatible(looser))
    assertEquals(listOf("lists.rows"), breaking(v1.copy(lists = mapOf("rows" to ListSpec(mapOf("label" to InputSpec(ValueType.String)), max = 2)))))
  }

  test("relaxing required is compatible") {
    val v2 = v1.copy(minor = 2, inputs = v1.inputs + ("title" to InputSpec(ValueType.String, maxLength = 20)))
    assertEquals(emptyList(), breaking(v2))
  }

  test("since above the minor or on a required input is a problem") {
    val bad = v1.copy(inputs = v1.inputs + ("later" to InputSpec(ValueType.String, since = 3)) + ("late" to InputSpec(ValueType.String, since = 1, required = true)))
    val problems = ContractEvolution.problems(bad)
    assertEquals(2, problems.size, problems.toString())
    assertTrue(problems.any { it.startsWith("later:") } && problems.any { it.startsWith("late:") })
  }

  test("a template requires the newest minor it uses") {
    val v3 = v1.copy(
      minor = 3,
      inputs = v1.inputs + ("subtitle" to InputSpec(ValueType.String, since = 2)),
      lists = mapOf("rows" to ListSpec(mapOf("label" to InputSpec(ValueType.String), "icon" to InputSpec(ValueType.Image, since = 3)), max = 3)),
      actions = v1.actions + ("share" to ActionSpec("share", since = 2)),
    )
    assertEquals(0, ContractEvolution.requiresMinor(v3, listOf("title", "rows.count", "rows.0.label", "theme.primary"), listOf("open")))
    assertEquals(2, ContractEvolution.requiresMinor(v3, listOf("title", "subtitle"), listOf("open")))
    assertEquals(2, ContractEvolution.requiresMinor(v3, listOf("title"), listOf("share")))
    assertEquals(3, ContractEvolution.requiresMinor(v3, listOf("rows.1.icon"), emptyList()))
  }

  test("a newer input with a default needs no newer minor") {
    val v2 = v1.copy(
      minor = 2,
      inputs = v1.inputs + ("compact" to InputSpec(ValueType.Bool, default = JsonPrimitive(false), since = 2)) +
        ("subtitle" to InputSpec(ValueType.String, since = 2)),
      lists = mapOf(
        "rows" to ListSpec(mapOf("label" to InputSpec(ValueType.String), "pinned" to InputSpec(ValueType.Bool, default = JsonPrimitive(false), since = 2)), max = 3),
        "tags" to ListSpec(mapOf("name" to InputSpec(ValueType.String, default = JsonPrimitive("x"))), max = 3, since = 2),
      ),
    )
    // An older app doesn't send them; it binds the defaults, so the template still plays there.
    assertEquals(0, ContractEvolution.requiresMinor(v2, listOf("title", "compact", "rows.count", "rows.0.pinned"), emptyList()))
    // Without a default, or in a newer list, it still needs the newer minor.
    assertEquals(2, ContractEvolution.requiresMinor(v2, listOf("subtitle"), emptyList()))
    assertEquals(2, ContractEvolution.requiresMinor(v2, listOf("tags.0.name"), emptyList()))
    // sinceOf still reports when each was added.
    assertEquals(2, ContractEvolution.sinceOf(v2, "compact"))
    // And an older app's data does bind against the newer contract, with the default.
    val bound = ContractBinder.bind(v2, buildJsonObject { put("title", "Hi") }) as BindResult.Ok
    assertEquals(NamedValue.B(false), bound.bindings.values["compact"])
  }

  test("action args follow the input rules") {
    val withArg = v1.copy(actions = mapOf("open" to ActionSpec("navigate", args = mapOf("route" to InputSpec(ValueType.String)))))
    fun arg(spec: InputSpec) = withArg.copy(minor = 2, actions = mapOf("open" to ActionSpec("navigate", args = mapOf("route" to spec))))
    fun breakingFrom(new: Contract) = ContractEvolution.compare(withArg, new).filter { it.breaking }.map { it.path }
    assertEquals(listOf("actions.open.args.route"), breakingFrom(arg(InputSpec(ValueType.String, required = true))))
    assertEquals(listOf("actions.open.args.route"), breakingFrom(arg(InputSpec(ValueType.String, maxLength = 10))))
    assertEquals(listOf("actions.open.args.route"), breakingFrom(arg(InputSpec(ValueType.Int))))
    val optionalArg = withArg.copy(minor = 2, actions = mapOf("open" to ActionSpec("navigate", args = withArg.actions.getValue("open").args + ("tab" to InputSpec(ValueType.String, since = 2)))))
    assertEquals(emptyList(), breakingFrom(optionalArg))
  }

  test("action args are checked on their own") {
    val c = v1.copy(actions = mapOf("open" to ActionSpec("navigate", args = mapOf(
      "later" to InputSpec(ValueType.String, since = 2),
      "late" to InputSpec(ValueType.String, since = 1, required = true),
    ))))
    val problems = ContractEvolution.problems(c)
    assertEquals(2, problems.size, problems.toString())
    assertTrue(problems.any { it.startsWith("actions.open.args.later:") } && problems.any { it.startsWith("actions.open.args.late:") })
    // An action added with its required args in the same minor is fine.
    val fresh = v1.copy(minor = 2, actions = mapOf("share" to ActionSpec("share", since = 2, args = mapOf("to" to InputSpec(ValueType.String, required = true, since = 2)))))
    assertEquals(emptyList(), ContractEvolution.problems(fresh))
  }
}

private val v1 = Contract(
  "c/card", 1, minor = 1,
  inputs = mapOf(
    "title" to InputSpec(ValueType.String, required = true, maxLength = 20),
    "count" to InputSpec(ValueType.Int, min = 0.0, max = 10.0),
  ),
  lists = mapOf("rows" to ListSpec(mapOf("label" to InputSpec(ValueType.String)), max = 3)),
  actions = mapOf("open" to ActionSpec("navigate")),
)

private fun breaking(new: Contract) = ContractEvolution.compare(v1, new).filter { it.breaking }.map { it.path }

private fun compatible(new: Contract) = ContractEvolution.compare(v1, new).filterNot { it.breaking }.map { it.path }
