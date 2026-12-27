package ee.schimke.livery.client

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import okio.ByteString

/** HTTP (or file, or asset) GET with conditional revalidation. Platforms bring their own. */
fun interface Fetcher {
  suspend fun get(url: String, etag: String?): FetchResult
}

/**
 * A [Fetcher] that follows redirects itself and asks before each hop, so a caller can keep a
 * request on hosts it trusts. [ImageResolver] needs one: checking only the first URL would let an
 * allowed host redirect the device anywhere.
 */
interface RedirectingFetcher : Fetcher {
  /**
   * @param maxBytes a body longer than this fails without being read past the limit: a declared
   *   `Content-Length` over it is refused before reading, and a stream stops one byte past it.
   */
  suspend fun get(url: String, etag: String?, maxBytes: Long = Long.MAX_VALUE, allowRedirect: (to: String) -> Boolean): FetchResult
}

sealed interface FetchResult {
  data class Ok(val bytes: ByteString, val etag: String?, val retryAfterSeconds: Long? = null) : FetchResult
  data object NotModified : FetchResult
  data class Failed(val status: Int?, val message: String, val retryAfterSeconds: Long? = null) : FetchResult
}

/**
 * Hashes and signature checks. Suspending, because the browser's WebCrypto is asynchronous. The JVM
 * and Android use [JavaCrypto]; iOS and the web pass their own (CryptoKit, WebCrypto) until Livery
 * ships them.
 */
interface Crypto {
  /** The SHA-256 of [bytes] as lowercase hex. Okio's, on every target; an implementation only overrides it for a test. */
  suspend fun sha256Hex(bytes: ByteString): String = bytes.sha256().hex()

  /** Verify an Ed25519 [signature] over [message] with the raw 32-byte [publicKey]. */
  suspend fun verifyEd25519(publicKey: ByteString, message: ByteString, signature: ByteString): Boolean
}

/** Content-addressed bytes: blobs and previews. Keys are sha256 hex. */
interface BlobStore {
  suspend fun get(sha256: String): ByteString?
  suspend fun put(sha256: String, bytes: ByteString)
  suspend fun delete(sha256: String)
  suspend fun keys(): Set<String>
}

/** Small named documents: the last good manifest, its metadata, installed designs, caps. */
interface KeyValueStore {
  suspend fun get(key: String): String?
  suspend fun put(key: String, value: String)
  suspend fun remove(key: String)
}

/**
 * Blobs in memory. Over [maxBytes] the oldest go first; the newest always stays, however large.
 */
@OptIn(ExperimentalAtomicApi::class)
class MemoryBlobStore(private val maxBytes: Long = Long.MAX_VALUE) : BlobStore {
  // Copied on each write, so slots reading on several threads never see a map being changed.
  private val map = AtomicReference<Map<String, ByteString>>(emptyMap())
  override suspend fun get(sha256: String) = map.load()[sha256]
  override suspend fun put(sha256: String, bytes: ByteString) = update { next ->
    next.remove(sha256)
    next[sha256] = bytes
    var total = next.values.sumOf { it.size.toLong() }
    val oldest = next.entries.iterator()
    while (total > maxBytes && next.size > 1) {
      total -= oldest.next().value.size
      oldest.remove()
    }
  }
  override suspend fun delete(sha256: String) = update { it.remove(sha256) }
  override suspend fun keys(): Set<String> = map.load().keys

  private inline fun update(change: (LinkedHashMap<String, ByteString>) -> Unit) {
    while (true) {
      val current = map.load()
      val next = LinkedHashMap(current).also(change)
      if (map.compareAndSet(current, next)) return
    }
  }
}

class MemoryKeyValueStore : KeyValueStore {
  private val map = LinkedHashMap<String, String>()
  override suspend fun get(key: String) = map[key]
  override suspend fun put(key: String, value: String) { map[key] = value }
  override suspend fun remove(key: String) { map.remove(key) }
}

fun interface Clock {
  fun nowEpochMs(): Long
}
