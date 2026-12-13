package ee.schimke.livery.client

import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlinx.coroutines.delay

/**
 * Options for developing an app on Livery, never for a release build: they make work that is usually too quick to see visible.
 */
object LiveryDevOptions {
  /**
   * Added to each piece of background work Livery does that is not already in memory: reading a template's or asset's bytes
   * (from the cache or the bundled catalog), each network fetch, preparing a document for the display, and loading a remote or
   * app image. Zero, the default, adds nothing.
   *
   * Set it (500 ms, say) to see what an app draws while that work runs: a placeholder, its fallback, a design replaced by
   * another. Nothing on the main thread is delayed, and nothing in composition: what draws from memory (a card after the first
   * of its template, a preloaded slot, `planNow`) still draws on its first frame, so whatever flickers with this set is a path
   * that waited on background work. Before a screen's first frame, a slot still waits only its host's first-frame budget.
   */
  @Volatile var backgroundDelay: Duration = Duration.ZERO

  /** Waits [backgroundDelay]: where a piece of Livery's background work starts. Never on the main thread. */
  suspend fun beforeBackgroundWork() {
    val d = backgroundDelay
    if (d.isPositive()) delay(d)
  }
}

/** [store], with [LiveryDevOptions.backgroundDelay] before each read of a blob's bytes. */
internal class DevDelayedBlobStore(private val store: BlobStore) : BlobStore by store {
  override suspend fun get(sha256: String): okio.ByteString? {
    LiveryDevOptions.beforeBackgroundWork()
    return store.get(sha256)
  }
}

/** [fetcher], with [LiveryDevOptions.backgroundDelay] before each fetch. */
internal class DevDelayedFetcher(private val fetcher: Fetcher) : Fetcher {
  override suspend fun get(url: String, etag: String?): FetchResult {
    LiveryDevOptions.beforeBackgroundWork()
    return fetcher.get(url, etag)
  }
}
