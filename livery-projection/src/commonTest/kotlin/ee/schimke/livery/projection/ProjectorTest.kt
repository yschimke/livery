package ee.schimke.livery.projection

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.livery.client.PlacementAnswer
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.InputSpec
import ee.schimke.livery.protocol.ListSpec
import ee.schimke.livery.protocol.Manifest
import ee.schimke.livery.protocol.NamedValue
import ee.schimke.livery.protocol.Projection
import ee.schimke.livery.protocol.ValueType
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** A record an app has never heard of, drawn through a contract it has. */
val ProjectorTest by testSuite {
  test("projects and binds a record") {
    val p = projection
    // Four tags against a contract that allows three: the projection has to trim, or it won't bind.
    val trimmed = p.copy(lists = mapOf("tags" to "value.tags.filter(t, t != 'atproto').map(t, {'label': t})"))
    val r = projector.project(manifest(trimmed), "fyi.example.blog.entry", entry, context)
    val ok = assertIs<ProjectionResult.Ok>(r).projected
    assertEquals(NamedValue.Str("Writing a CEL interpreter in an afternoo"), ok.bindings.values["title"])
    assertEquals(NamedValue.Str("Blog post by @alice.example"), ok.bindings.values["subtitle"])
    assertEquals(NamedValue.B(true), ok.bindings.values["hasImage"])
    assertEquals(NamedValue.I(3), ok.bindings.values["tags.count"])
    assertEquals(NamedValue.Str("remote-compose"), ok.bindings.values["tags.2.label"])
    assertEquals(mapOf("record.kind" to "blog"), ok.facts)

    // Untrimmed, it fails the contract's gate: a projection can't push past ContractBinder.
    val failed = projector.project(manifest(p), "fyi.example.blog.entry", entry, context)
    val none = assertIs<ProjectionResult.None>(failed)
    assertTrue(none.problems.any { "at most 3" in it.message }, none.problems.toString())
  }

  test("an absent optional leaves the input unset") {
    val p = projection.copy(lists = emptyMap())
    val noCover = JsonObject(entry - "cover")
    val ok = assertIs<ProjectionResult.Ok>(projector.project(manifest(p), "fyi.example.blog.entry", noCover, context)).projected
    assertEquals(null, ok.bindings.values["image"])
    assertEquals(NamedValue.B(false), ok.bindings.values["hasImage"])
  }

  test("a servers answer is read by its kinds projection") {
    val m = manifest(projection.copy(lists = emptyMap()))
    val answers = ProjectedAnswers(projector) { context }
    val dataset = answers.read(m, PlacementAnswer("card-1", "fyi.example.blog.entry", entry))!!
    assertEquals("Blog post by @alice.example", (dataset.data["subtitle"] as kotlinx.serialization.json.JsonPrimitive).content)
    assertEquals(mapOf("record.kind" to "blog"), dataset.facts)
    assertEquals(null, answers.read(m, PlacementAnswer("card-2", "another.kind", entry)))
  }

  test("too deep input fails the projection") {
    val p = projection.copy(lists = emptyMap())
    var deep: kotlinx.serialization.json.JsonElement = Json.parseToJsonElement("1")
    repeat(100_000) { deep = kotlinx.serialization.json.JsonArray(listOf(deep)) }
    val r = assertIs<ProjectionResult.None>(projector.project(manifest(p), "fyi.example.blog.entry", JsonObject(entry + ("extra" to deep)), context))
    assertTrue(r.problems.any { "nests too deeply" in it.message }, r.problems.toString())
  }

  test("the guard skips") {
    val p = projection.copy(lists = emptyMap())
    val draft = JsonObject(entry + ("visibility" to Json.parseToJsonElement("\"draft\"")))
    assertEquals(ProjectionResult.None(), projector.project(manifest(p), "fyi.example.blog.entry", draft, context))
  }

  test("other kinds and revoked projections never apply") {
    val p = projection.copy(lists = emptyMap())
    assertEquals(ProjectionResult.None(), projector.project(manifest(p), "fyi.example.other", entry, context))
    assertEquals(ProjectionResult.None(), projector.project(manifest(p.copy(revoked = true)), "fyi.example.blog.entry", entry, context))
    // Its contract isn't in the catalog: nothing to bind against.
    assertEquals(ProjectionResult.None(), projector.project(manifest(p.copy(contract = "social/other@1")), "fyi.example.blog.entry", entry, context))
  }

  test("higher priority wins and a failure falls through") {
    val plain = projection.copy(id = "plain", lists = emptyMap(), inputs = mapOf("title" to "'plain'"))
    val broken = plain.copy(id = "broken", priority = 10, inputs = mapOf("title" to "value.missing"))
    val r = projector.project(manifest(plain, broken), "fyi.example.blog.entry", entry, context)
    assertEquals("plain", assertIs<ProjectionResult.Ok>(r).projected.projection.id)

    val fancy = plain.copy(id = "fancy", priority = 5, inputs = mapOf("title" to "'fancy'"))
    val r2 = projector.project(manifest(plain, fancy), "fyi.example.blog.entry", entry, context)
    assertEquals("fancy", assertIs<ProjectionResult.Ok>(r2).projected.projection.id)
  }

  test("declaration problems") {
    val p = Projection(
      id = "bad",
      kind = "k",
      contract = "social/record@1",
      `when` = "value.x ==",
      inputs = mapOf("nope" to "1", "theme.primary" to "'#ff0000'", "title" to "undeclared"),
      lists = mapOf("other" to "[]"),
    )
    val problems = Projector.declarationProblems(p, card)
    assertEquals(
      listOf(
        "when: unexpected end of expression at 10",
        "inputs.nope: not an input of social/record@1",
        "inputs.theme.primary: a theme role is the host's to fill",
        "inputs.title: undeclared reference to 'undeclared' at 0",
        "lists.other: not a list of social/record@1",
      ),
      problems,
    )
  }
}

private val card = Contract(
  id = "social/record",
  major = 1,
  inputs = mapOf(
    "title" to InputSpec(ValueType.String, required = true, maxLength = 40),
    "subtitle" to InputSpec(ValueType.String, maxLength = 80),
    "image" to InputSpec(ValueType.Image),
    "hasImage" to InputSpec(ValueType.Bool),
    "theme.primary" to InputSpec(ValueType.Color, role = "primary"),
  ),
  lists = mapOf(
    "tags" to ListSpec(item = mapOf("label" to InputSpec(ValueType.String, maxLength = 20)), max = 3),
  ),
)

// An AT Protocol blog entry, as `com.atproto.repo.getRecord` returns its value.
private val entry = Json.parseToJsonElement(
  """
    {
      "${'$'}type": "fyi.example.blog.entry",
      "title": "Writing a CEL interpreter in an afternoon, and what it taught me about Remote Compose",
      "visibility": "public",
      "tags": ["kotlin", "cel", "remote-compose", "atproto"],
      "cover": "https://cdn.example/cover.jpg"
    }
    """,
).jsonObject

private val context = Json.parseToJsonElement("""{"author": {"handle": "alice.example"}}""").jsonObject

private val projection = Projection(
  id = "blog-entry",
  kind = "fyi.example.blog.entry",
  contract = "social/record@1",
  `when` = "value.?visibility.orValue('public') == 'public'",
  inputs = mapOf(
    "title" to "value.title.truncate(40)",
    "subtitle" to "'Blog post by @' + context.author.handle",
    "image" to "value.?cover",
    "hasImage" to "has(value.cover)",
  ),
  lists = mapOf("tags" to "value.?tags.orValue([]).filter(t, size(t) <= 20).map(t, {'label': t})"),
  facts = mapOf("record.kind" to "'blog'"),
)

private fun manifest(vararg projections: Projection) = Manifest(
  catalog = "test",
  serial = 1,
  generatedAtEpochMs = 0,
  expiresAtEpochMs = Long.MAX_VALUE,
  contracts = listOf(card),
  projections = projections.toList(),
)

private val projector = Projector()
