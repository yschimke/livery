package ee.schimke.livery.client

import de.infix.testBalloon.framework.core.testSuite
import okio.ByteString.Companion.toByteString
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.Design
import ee.schimke.livery.protocol.Manifest
import ee.schimke.livery.protocol.PlayerCapabilities
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.protocol.TemplateEntry
import ee.schimke.livery.protocol.TemplateEvent
import ee.schimke.livery.protocol.TemplateRef
import ee.schimke.livery.publisher.CatalogConfig
import ee.schimke.livery.publisher.TemplateProcessor
import ee.schimke.livery.publisher.TemplateSpec
import java.io.File
import java.security.MessageDigest
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Keeps the experimental shared fixture tied to real capture bytes and Livery's existing gates. */
val ComponentPreviewFixtureTest by testSuite {
  test("descriptor pins the real eligible artifact and binds its data") {
    val actualHash = MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()).joinToString("") { "%02x".format(it) }
    assertEquals(actualHash, ref.sha256, "recapturing requires an intentional preview fixture revision")
    assertEquals(contract.ref, ref.contract)
    assertIs<BindResult.Ok>(ContractBinder.bind(contract, data))
    val manifest = Manifest(catalog = "two-way", serial = 1, generatedAtEpochMs = 0, expiresAtEpochMs = 1,
      contracts = listOf(contract), designs = listOf(design), templates = listOf(entry))
    val caps = PlayerCapabilities("in-app", 7, setOf("androidx"))
    val query = TemplateQuery(contract.ref, caps, widthDp = 360, designId = ref.designId)
    assertEquals(entry, TemplateSelector.select(manifest, query))
    assertNull(TemplateSelector.select(manifest, query.copy(caps = caps.copy(maxRcApiLevel = 6))))
    assertNull(TemplateSelector.select(manifest, query.copy(widthDp = 100)))
  }

  testSuite("fixture data uses the existing binding gate") {
    for (element in cases.getValue("dataCases").jsonArray) {
      val case = element.jsonObject
      test(case.getValue("name").jsonPrimitive.content) {
        assertEquals(case.getValue("accepted").jsonPrimitive.boolean,
          ContractBinder.bind(contract, case.getValue("data").jsonObject) is BindResult.Ok)
      }
    }
  }

  test("action trace rejects invalid writes and keeps previews independent") {
    val states = mutableMapOf("a" to JsonObject(data.toMap()), "b" to JsonObject(data.toMap()))
    val events = mutableListOf<TemplateEvent>()
    for (element in cases.getValue("actionTrace").jsonArray) {
      val step = element.jsonObject
      val session = step.getValue("session").jsonPrimitive.content
      val before = states.getValue(session)
      val bindings = assertIs<BindResult.Ok>(ContractBinder.bind(contract, before)).bindings
      val plan = RenderPlan(LoadedTemplate(entry, design, bytes, LoadedTemplate.Origin.Bundled, contract), contract, bindings)
      val router = ActionRouter(
        handlers = mapOf("set" to { _, action, args ->
          val input = assertNotNull(contract.actions.getValue(action).input)
          states[session] = JsonObject(states.getValue(session) + (input to JsonPrimitive(args.getValue("value").toInt())))
        }),
        urlAllowlist = { false }, events = EventSink { events += it }, clock = { 1 },
      )
      router.dispatch(plan, step.getValue("action").jsonPrimitive.content,
        step.getValue("args").jsonObject.mapValues { it.value.jsonPrimitive.content })
      assertEquals(if (step.getValue("accepted").jsonPrimitive.boolean) TemplateEvent.Type.Action else TemplateEvent.Type.Error,
        events.last().type, step.toString())
      val quantities = states.mapValues { it.value.getValue("quantity").jsonPrimitive.int }
      assertEquals(step.getValue("quantities").jsonObject.mapValues { it.value.jsonPrimitive.int }, quantities, step.toString())
      states.values.forEach { assertIs<BindResult.Ok>(ContractBinder.bind(contract, it)) }
    }
  }
}

private val source = File("../samples")

// The two-way catalog as built: quantity-stepper's .rc is captured from Kotlin, never committed.
private val samples by lazy { File(requireNotNull(System.getProperty("livery.samples.two-way")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }).parentFile }

private val json = Json { ignoreUnknownKeys = true }

private val descriptor by lazy { read("component-preview/preview.json", source) }

private val cases by lazy { read("component-preview/cases.json", source) }

private val contract by lazy { json.decodeFromJsonElement(Contract.serializer(), read("two-way/contracts/quantity.json")) }

private val ref by lazy { json.decodeFromJsonElement(TemplateRef.serializer(), descriptor.getValue("template")) }

private val data by lazy { descriptor.getValue("data").jsonObject }

private val captured by lazy { File(samples, "two-way/designs/quantity-stepper/in-app.rc").readBytes().toByteString() }

private val sidecar by lazy { read("two-way/designs/quantity-stepper/in-app.json") }

// What the catalog publishes, and so what a preview pins: the captured document through the build's template
// processors (by default, its default animations turned off), under this design's sidecar and catalog.
private val bytes by lazy {
    TemplateProcessor.Defaults.fold(captured) { document, processor ->
      processor.process(document, json.decodeFromJsonElement(TemplateSpec.serializer(), sidecar), json.decodeFromJsonElement(CatalogConfig.serializer(), read("two-way/catalog.json")))
    }
}

private val target by lazy { json.decodeFromJsonElement(Target.serializer(), sidecar.getValue("target")) }

private val entry by lazy { TemplateEntry(ref.sha256!!, bytes.size.toLong(), ref.designId!!, contract.ref, target) }

private val design by lazy { Design(ref.designId!!, contract.ref, "Quantity stepper") }

private fun read(path: String, root: File = samples): JsonObject = json.parseToJsonElement(File(root, path).readText()).jsonObject
