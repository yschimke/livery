package ee.schimke.livery.samples.car

import androidx.car.app.CarContext
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.core.graphics.drawable.IconCompat
import ee.schimke.livery.car.CarLayout
import ee.schimke.livery.car.CarScreenData
import ee.schimke.livery.car.CarTap
import ee.schimke.livery.car.ExperimentalLiveryCar
import ee.schimke.livery.car.LiveryCarScreen
import ee.schimke.livery.protocol.Contract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * One contract's data in whichever layout file is chosen: "Layout" in the header moves to the next.
 * Nothing here knows what a layout looks like, so a new file in `layouts/` needs no code. A real app
 * would fetch them and keep the bundled ones last.
 */
@OptIn(ExperimentalLiveryCar::class)
class ControlsScreen(carContext: CarContext) : LiveryCarScreen(carContext) {
  private val contract by lazy { Json { ignoreUnknownKeys = true }.decodeFromString(Contract.serializer(), asset("contracts/controls.json")) }
  private var home: JsonObject? = null
  private var chosen = 0

  override suspend fun load(): CarScreenData = withContext(Dispatchers.IO) {
    val layouts = carContext.assets.list("layouts").orEmpty().sorted().map { CarLayout.parse(asset("layouts/$it")) }
    val data = home ?: contract.examples.getValue("evening").also { home = it }
    val first = chosen % layouts.size
    CarScreenData(layouts.drop(first) + layouts.take(first), contract, data)
  }

  override suspend fun onTap(tap: CarTap) {
    if (tap.action != "toggle") return
    val data = home ?: return
    val controls = data.getValue("controls").jsonArray.map { it.jsonObject }.map { control ->
      if (control.getValue("id").jsonPrimitive.content != tap.args["id"]) return@map control
      val on = control["is_on"]?.jsonPrimitive?.booleanOrNull != true
      val door = control.getValue("kind").jsonPrimitive.content == "door"
      val state = if (door) (if (on) "Open" else "Closed") else (if (on) "On" else "Off")
      JsonObject(control + mapOf("is_on" to JsonPrimitive(on), "state" to JsonPrimitive(state)))
    }
    home = JsonObject(data + ("controls" to JsonArray(controls)))
  }

  override fun icon(ref: String): CarIcon? = when (ref) {
    "light" -> R.drawable.ic_light
    "door" -> R.drawable.ic_door
    "climate" -> R.drawable.ic_climate
    else -> null
  }?.let { CarIcon.Builder(IconCompat.createWithResource(carContext, it)).setTint(androidx.car.app.model.CarColor.DEFAULT).build() }

  override fun endActions(): List<Action> = listOf(
    Action.Builder().setTitle("Layout").setOnClickListener {
      chosen++
      refresh()
    }.build(),
  )

  private fun asset(path: String): String = carContext.assets.open(path).bufferedReader().use { it.readText() }
}
