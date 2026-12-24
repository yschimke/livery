package ee.schimke.livery.car

import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Header
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import ee.schimke.livery.protocol.Contract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/** What a car screen is made from: [layouts] best first, the app's bundled one last. */
@ExperimentalLiveryCar
data class CarScreenData(
  val layouts: List<CarLayout>,
  val contract: Contract,
  val data: JsonObject,
  val context: JsonObject = JsonObject(emptyMap()),
)

/** A car screen drawn from a [CarLayout]: loads, shows, and loads again after a tap or [refresh]. */
@ExperimentalLiveryCar
abstract class LiveryCarScreen(carContext: CarContext) : Screen(carContext) {
  private val scope = MainScope()
  private var loading: Job? = null
  private var result: CarResult? = null

  init {
    lifecycle.addObserver(object : DefaultLifecycleObserver {
      override fun onStart(owner: LifecycleOwner) = refresh()
      override fun onDestroy(owner: LifecycleOwner) = scope.cancel()
    })
  }

  /** The layouts and data to show. Called on the main thread; suspend for anything slow. */
  protected abstract suspend fun load(): CarScreenData

  /** A tap, already checked against the contract. The screen loads again when it returns. */
  protected abstract suspend fun onTap(tap: CarTap)

  /** An item's image, from what is already on the device. */
  protected open fun icon(ref: String): CarIcon? = null

  /** What a grid item shows without its icon. */
  protected open val placeholder: CarIcon get() = CarIcon.APP_ICON

  protected open val startAction: Action get() = Action.APP_ICON

  protected open fun endActions(): List<Action> = emptyList()

  /** What to show when no layout fits, or [load] failed. */
  protected open fun fallback(problems: List<String>): Template =
    MessageTemplate.Builder("This screen isn't available right now")
      .setHeader(Header.Builder().setStartHeaderAction(startAction).setTitle(carContext.applicationInfo.loadLabel(carContext.packageManager)).build())
      .build()

  /** Loads again, replacing a load still running. */
  fun refresh() {
    loading?.cancel()
    loading = scope.launch { reload() }
  }

  private suspend fun reload() {
    val next = attempt("load") { load().let { CarBinder.bind(it.layouts, it.contract, it.data, it.context) } }
    // The car limits how often a screen may change, so say nothing when nothing did.
    if (next == result) return
    result = next
    when (next) {
      is CarResult.Ok -> next.problems
      is CarResult.Failed -> next.problems
    }.forEach { Log.w(TAG, it) }
    invalidate()
  }

  private suspend fun attempt(what: String, block: suspend () -> CarResult): CarResult = try {
    block()
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    CarResult.Failed(listOf("$what: ${e.message ?: e::class.java.simpleName}"))
  }

  final override fun onGetTemplate(): Template = when (val now = result) {
    null -> MessageTemplate.Builder("Loading").setLoading(true)
      .setHeader(Header.Builder().setStartHeaderAction(startAction).build()).build()
    is CarResult.Failed -> fallback(now.problems)
    is CarResult.Ok -> CarTemplates(carContext, placeholder, ::icon, ::tapped).template(now.content, startAction, endActions())
  }

  private fun tapped(tap: CarTap) {
    scope.launch {
      try {
        onTap(tap)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "tap ${tap.action} failed", e)
      }
      refresh()
    }
  }

  private companion object {
    const val TAG = "LiveryCar"
  }
}
