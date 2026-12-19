package ee.schimke.livery.client

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Remembers, across launches, the templates that took the app down while they drew, so a template
 * that crashes the process does so once rather than on every launch until a refresh replaces it.
 *
 * Before a template's first card in a process is shown, [arm] records its hash in [store] (one
 * small write); once that card has drawn for a while without the process ending, [drawn] clears
 * it. A hash still recorded when the next process starts is one whose card was on screen when the
 * process died: [quarantined] returns it, from then on, and the host treats it as a template it
 * cannot play, drawing the app's fallback. The quarantine is by content: a catalog that publishes
 * the design again (a fixed template, so another hash) plays it, and the old hash is simply never
 * asked for again. At most [maxQuarantined] hashes are kept, the oldest dropped first.
 *
 * A process that ends for another reason while a template's first card is drawing (killed in the
 * background within that moment) quarantines it too: the same cost as a crash, the app's own card
 * until the catalog changes, and never a blank slot.
 *
 * Given an [appVersion], the quarantine lasts only while the app stays at that version: the first
 * process of another version (an update, or a rollback) starts with none, since the crash may
 * have been the player's and the update its fix. A template that still crashes is quarantined
 * again, after one more crash. Null keeps the quarantine across versions.
 */
class CrashGuard(
  private val store: KeyValueStore,
  private val maxQuarantined: Int = 64,
  private val appVersion: String? = null,
) {
  private val mutex = Mutex()
  @kotlin.concurrent.Volatile private var loaded: Set<String>? = null
  // Hashes armed in this process (their marker written), with how many cards claim each, and
  // those whose card has drawn since.
  private val armed = LinkedHashMap<String, Int>()
  private val cleared = HashSet<String>()
  // [cleared], for [hasDrawn] to read without the lock.
  @kotlin.concurrent.Volatile private var drawnNow: Set<String> = emptySet()

  /**
   * Whether a card of [sha256] has drawn in this process: a later card may draw it at once, with no
   * marker. Never suspends.
   */
  fun hasDrawn(sha256: String): Boolean = sha256 in drawnNow

  /**
   * Joins the claims on [sha256] without suspending, when another card already holds one (its
   * marker is written): true, and one more claim for [drawn] or [release] to end. False, and nothing
   * to release, when no card holds one, or the guard is busy: then [arm] it.
   */
  fun tryJoin(sha256: String): Boolean {
    if (!mutex.tryLock()) return false
    try {
      val claims = armed[sha256] ?: return false
      armed[sha256] = claims + 1
      return true
    } finally {
      mutex.unlock()
    }
  }

  private fun updateDrawnLocked() {
    drawnNow = cleared.toSet()
  }

  /**
   * The hashes whose card was drawing when an earlier process ended. Read once per process (the
   * markers that process left are moved into the quarantine); later calls answer from memory.
   */
  suspend fun quarantined(): Set<String> = mutex.withLock { loadLocked() }

  /** Whether [sha256] is quarantined; reads the store on the first call of a process. */
  suspend fun isQuarantined(sha256: String): Boolean = sha256 in quarantined()

  /** The quarantine, if it has been read in this process; never reads the store. */
  fun quarantinedNow(): Set<String>? = loaded

  /**
   * Records that a card of [sha256] is about to draw for the first time in this process: a claim
   * that [drawn] or [release] ends. Only the first claim on a hash writes. False, and nothing to
   * release, for a hash already drawn in this process, which is never armed again.
   */
  suspend fun arm(sha256: String): Boolean {
    mutex.withLock {
      loadLocked()
      if (sha256 in cleared) return false
      val claims = armed[sha256] ?: 0
      armed[sha256] = claims + 1
      if (claims == 0) writeArmedLocked()
      updateDrawnLocked()
      return true
    }
  }

  /** [sha256]'s card drew and the process lived on: it is no longer suspected, by any claim. */
  suspend fun drawn(sha256: String) {
    mutex.withLock {
      cleared += sha256
      if (armed.remove(sha256) != null) writeArmedLocked()
      updateDrawnLocked()
    }
  }

  /**
   * One claim from [arm] ends without its card drawing (its slot left first): once no card is
   * about to draw [sha256], it is no longer suspected, though a later card arms it again.
   */
  suspend fun release(sha256: String) {
    mutex.withLock {
      val claims = armed[sha256] ?: return
      if (claims > 1) {
        armed[sha256] = claims - 1
      } else {
        armed.remove(sha256)
        writeArmedLocked()
        updateDrawnLocked()
      }
    }
  }

  private suspend fun writeArmedLocked() {
    if (armed.isEmpty()) store.remove(DRAWING) else store.put(DRAWING, armed.keys.joinToString(SEPARATOR))
  }

  /** Forgets every quarantined hash (a developer option; an [appVersion] change does this itself). */
  suspend fun clear() {
    mutex.withLock {
      loaded = emptySet()
      armed.clear()
      updateDrawnLocked()
      store.remove(QUARANTINED)
      store.remove(DRAWING)
    }
  }

  private suspend fun loadLocked(): Set<String> {
    loaded?.let { return it }
    if (appVersion != null && store.get(VERSION) != appVersion) {
      // Another version's markers and quarantine say nothing about this one's player.
      store.remove(QUARANTINED)
      store.remove(DRAWING)
      store.put(VERSION, appVersion)
    }
    val before = split(store.get(QUARANTINED))
    val crashed = split(store.get(DRAWING))
    val all = (before + crashed).toList().takeLast(maxQuarantined).toSet()
    if (crashed.isNotEmpty() || all.size != before.size) {
      store.put(QUARANTINED, all.joinToString(SEPARATOR))
      store.remove(DRAWING)
    }
    loaded = all
    return all
  }

  private fun split(value: String?): Set<String> =
    value?.split(SEPARATOR)?.filter { it.isNotBlank() }?.toCollection(LinkedHashSet()).orEmpty()

  companion object {
    internal const val DRAWING = "livery.crash-guard.drawing"
    internal const val QUARANTINED = "livery.crash-guard.quarantined"
    internal const val VERSION = "livery.crash-guard.app-version"

    /**
     * The start of the `detail` of the error event a host sends when a quarantined template is
     * first asked for in a process, so analytics can tell a crash from other errors.
     */
    const val CRASH_DETAIL_PREFIX = "crash:"
    private const val SEPARATOR = ","
  }
}
