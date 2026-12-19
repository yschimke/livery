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
 */
class CrashGuard(private val store: KeyValueStore, private val maxQuarantined: Int = 64) {
  private val mutex = Mutex()
  private var loaded: Set<String>? = null
  // Hashes armed in this process (their marker written), and those whose card has drawn since.
  private val armed = LinkedHashSet<String>()
  private val cleared = HashSet<String>()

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
   * Records that [sha256]'s first card in this process is about to draw. Only the first call for a
   * hash writes; a hash already drawn in this process is never armed again.
   */
  suspend fun arm(sha256: String) {
    mutex.withLock {
      loadLocked()
      if (sha256 in cleared || !armed.add(sha256)) return
      store.put(DRAWING, armed.joinToString(SEPARATOR))
    }
  }

  /** [sha256]'s card drew and the process lived on: it is no longer suspected. */
  suspend fun drawn(sha256: String) {
    mutex.withLock {
      cleared += sha256
      if (!armed.remove(sha256)) return
      if (armed.isEmpty()) store.remove(DRAWING) else store.put(DRAWING, armed.joinToString(SEPARATOR))
    }
  }

  /** Forgets every quarantined hash (a developer option, or after the app was updated). */
  suspend fun clear() {
    mutex.withLock {
      loaded = emptySet()
      armed.clear()
      store.remove(QUARANTINED)
      store.remove(DRAWING)
    }
  }

  private suspend fun loadLocked(): Set<String> {
    loaded?.let { return it }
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
    private const val SEPARATOR = ","
  }
}
