package ee.schimke.livery.embed

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The open sessions by number, which is what JavaScript and Dart hold, and the calls they make of
 * them. A platform channel or a native module only forwards [call], so the two speak one protocol.
 * Used from the main thread, as views are; the work itself leaves it.
 */
object LiveryEmbedSessions {
  private class Open(val id: Int, val session: Deferred<LiveryEmbedSession>, var holders: Int)

  internal var main: CoroutineDispatcher? = null
  private val scope by lazy { CoroutineScope(SupervisorJob() + (main ?: Dispatchers.Main)) }
  private val byConfig = LinkedHashMap<String, Open>()
  private val listeners = LinkedHashSet<(Int, String) -> Unit>()
  private var next = 1

  /** The session [id] names, once it has opened. */
  @OptIn(ExperimentalCoroutinesApi::class)
  operator fun get(id: Int): LiveryEmbedSession? =
    byConfig.values.firstOrNull { it.id == id }?.session?.takeIf { it.isCompleted && it.getCompletionExceptionOrNull() == null }?.getCompleted()

  /** Every session's events ([LiveryEmbedSession.onEvent]) with the session's number; called on the main thread. */
  fun listen(listener: (session: Int, event: String) -> Unit) { listeners += listener }

  fun unlisten(listener: (session: Int, event: String) -> Unit) { listeners -= listener }

  /**
   * [method] with [args], a JSON object; [done] gets its result or its error, on the main thread.
   * - `open` `{config}` (an [EmbedConfig]): the session's number. The same configuration is the same
   *   session, so an app's code reloading doesn't open its catalog twice.
   * - `close` `{session}`: closed once everything that opened it has closed it.
   * - `refresh`, `components` `{session}` and `catalogSchema` `{session, catalogId}`: as [LiveryEmbedSession]'s.
   */
  fun call(platform: EmbedPlatform, method: String, args: String, done: (result: String?, error: String?) -> Unit) {
    scope.launch {
      val result = try {
        val given = EmbedJson.parseToJsonElement(args).jsonObject
        Result.success(answer(platform, method, given))
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Result.failure(e)
      }
      done(result.getOrNull(), result.exceptionOrNull()?.let { it.message ?: it.toString() })
    }
  }

  private suspend fun answer(platform: EmbedPlatform, method: String, args: JsonObject): String {
    if (method == "open") return open(args.getValue("config").toString(), platform).toString()
    val id = args.getValue("session").jsonPrimitive.int
    if (method == "close") { close(id); return "" }
    val session = requireNotNull(this[id]) { "session $id is closed" }
    return when (method) {
      "refresh" -> session.refresh()
      "components" -> session.components()
      "catalogSchema" -> session.catalogSchema((args.getValue("catalogId") as JsonPrimitive).content)
      else -> throw IllegalArgumentException("no such call: $method")
    }
  }

  private suspend fun open(config: String, platform: EmbedPlatform): Int {
    val open = byConfig.getOrPut(config) {
      val id = next++
      Open(id, scope.async {
        LiveryEmbedSession.open(config, platform).also { session ->
          session.onEvent = { event -> scope.launch { listeners.toList().forEach { it(id, event) } } }
        }
      }, 0)
    }
    open.holders++
    try {
      open.session.await()
    } catch (e: Exception) {
      // Not kept: the next open tries again.
      if (byConfig[config] === open) byConfig.remove(config)
      throw e
    }
    return open.id
  }

  private fun close(id: Int) {
    val (config, open) = byConfig.entries.firstOrNull { it.value.id == id } ?: return
    if (--open.holders == 0) {
      val session = this[id]
      byConfig.remove(config)
      session?.close()
    }
  }
}
