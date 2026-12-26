package ee.schimke.livery.car

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.livery.protocol.Contract
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@OptIn(ExperimentalLiveryCar::class)
internal object CarSamples {
  private val dir = File("../samples/car")
  val contract: Contract = Json { ignoreUnknownKeys = true }.decodeFromString(File(dir, "contracts/controls.json").readText())
  val data: JsonObject = contract.examples.getValue("evening")
  val list = layout("controls-list")
  val arriving = layout("controls-arriving")

  fun layout(name: String): CarLayout = CarLayout.parse(File(dir, "layouts/$name.json").readText())

  fun content(layout: CarLayout): CarContent = assertIs<CarResult.Ok>(CarBinder.bind(listOf(layout), contract, data)).content
}

@OptIn(ExperimentalLiveryCar::class)
val CarBinderTest by testSuite {
  robolectricTestSuite<CarBinderTestContent>("API 35", testConfig = TestConfig.robolectric { sdk = 35 })
}

@OptIn(ExperimentalLiveryCar::class)
internal class CarBinderTestContent : RobolectricTestSuiteContent({
  test("one dataset in two layouts") {
    val list = CarSamples.content(CarSamples.list)
    assertEquals("Home", list.title)
    assertEquals(listOf("Garage door", "Gate", "Porch light", "Kitchen", "Heating"), list.sections.single().items.map { it.title })
    assertEquals(CarContent.Item("Garage door", "Closed", "door", CarTap("toggle", mapOf("id" to "garage"))), list.sections.single().items.first())

    val arriving = CarSamples.content(CarSamples.arriving)
    assertEquals("Home", arriving.title)
    assertEquals(listOf(CarSection.Style.Grid to 2, CarSection.Style.List to 3), arriving.sections.map { it.style to it.items.size })
  }

  test("an item can read its index and the apps context") {
    val section = CarSection(each = "value.controls", item = CarSection.Item("string(index + 1) + '. ' + item.name", text = "context.place"))
    val layout = CarSamples.list.copy(sections = listOf(section))
    val result = CarBinder.bind(listOf(layout), CarSamples.contract, CarSamples.data, JsonObject(mapOf("place" to JsonPrimitive("Nearby"))))
    val second = assertIs<CarResult.Ok>(result).content.sections.single().items[1]
    assertEquals(CarContent.Item("2. Gate", "Nearby", null, null), second)
  }

  run {
    fun item(edit: CarSection.Item.() -> CarSection.Item) =
      CarSamples.list.copy(id = "new", sections = CarSamples.list.sections.map { it.copy(item = it.item.edit()) })
    val bad = mapOf(
      "undeclared action" to item { copy(tap = CarSection.Tap("unlock")) },
      "missing argument" to item { copy(tap = CarSection.Tap("toggle")) },
      "sections[0].item.title" to item { copy(title = "item.nope") },
      "sections[0].item.text: not a string" to item { copy(text = "index") },
      "is for other/thing@1" to CarSamples.list.copy(id = "new", contract = "other/thing@1"),
      "title: no value" to CarSamples.list.copy(id = "new", title = "''"),
      "sections[0].item.title: no value" to item { copy(title = "''") },
      "title:" to CarSamples.list.copy(id = "new", title = "value."),
    )
    for ((why, layout) in bad) test("a layout with '$why' falls back to the next one") {
      val result = assertIs<CarResult.Ok>(CarBinder.bind(listOf(layout, CarSamples.list), CarSamples.contract, CarSamples.data), why)
      assertEquals("controls-list", result.content.layoutId)
      assertTrue(why in result.problems.single(), "$why: ${result.problems}")
      assertIs<CarResult.Failed>(CarBinder.bind(listOf(layout), CarSamples.contract, CarSamples.data))
    }
  }

  test("data that breaks the contract is refused") {
    val data = JsonObject(CarSamples.data - "title")
    assertIs<CarResult.Failed>(CarBinder.bind(listOf(CarSamples.list), CarSamples.contract, data))
  }

  test("a layout with a field this version lacks is not read") {
    assertFailsWith<IllegalArgumentException> { CarLayout.parse("""{"id":"x","contract":"a/b@1","title":"'x'","sections":[],"map":true}""") }
  }
})
