package ee.schimke.livery.embed

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeUIViewController
import ee.schimke.livery.client.BlobStore
import ee.schimke.livery.client.Clock
import ee.schimke.livery.client.Crypto
import ee.schimke.livery.client.KeyValueStore
import ee.schimke.livery.client.TemplateRepository
import ee.schimke.livery.protocol.Manifest
import kotlin.random.Random
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.SYSTEM
import platform.Foundation.NSBundle
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.timeIntervalSince1970
import platform.UIKit.UIViewController

/**
 * What Swift gives Livery: CryptoKit's Ed25519, which Kotlin can't call. Implement it with
 * `Curve25519.Signing.PublicKey(rawRepresentation: publicKey).isValidSignature(signature, for: message)`.
 */
interface LiveryEmbedVerifier {
  fun verify(publicKey: NSData, message: NSData, signature: NSData): Boolean
}

/** The calls JavaScript and Dart make on iOS, for a native module or a method channel to forward. */
class LiveryEmbedApple(verifier: LiveryEmbedVerifier) {
  private val platform = EmbedPlatform(
    crypto = object : Crypto {
      override suspend fun verifyEd25519(publicKey: ByteString, message: ByteString, signature: ByteString): Boolean =
        verifier.verify(publicKey.data(), message.data(), signature.data())
    },
    stores = { name ->
      val caches = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).first() as String
      val dir = caches.toPath() / "livery" / name
      EmbedPlatform.Stores(PathBlobStore(dir / "blobs"), PathKeyValueStore(dir / "values"))
    },
    clock = Clock { (NSDate().timeIntervalSince1970 * 1000).toLong() },
    bundled = ::bundled,
  )

  /** [LiveryEmbedSessions.call]. */
  fun call(method: String, args: String, done: (result: String?, error: String?) -> Unit) = LiveryEmbedSessions.call(platform, method, args, done)

  /** [LiveryEmbedSessions.listen], until the returned function is called. */
  fun listen(listener: (session: Int, event: String) -> Unit): () -> Unit {
    LiveryEmbedSessions.listen(listener)
    return { LiveryEmbedSessions.unlisten(listener) }
  }
}

/**
 * A [LiveryEmbedCard] in a view controller, for a host that isn't a Compose app. Add
 * [viewController] to the controller the view is in, or its card never draws. [onMessage] gets the
 * card's messages on the main thread; its `size` is how tall the host should make the view.
 */
class LiveryEmbedCardController(private val onMessage: (String) -> Unit) {
  private var card by mutableStateOf<LiveryEmbedCard?>(null)

  @OptIn(ExperimentalComposeUiApi::class)
  // Clear, so the screen behind shows at the card's corners.
  val viewController: UIViewController by lazy { ComposeUIViewController(configure = { opaque = false }) { card?.Content() } }

  /** Draws [request] (an [EmbedRequest] as JSON) with [session]'s catalog; false when that session isn't open. */
  fun update(session: Int, request: String): Boolean {
    val open = LiveryEmbedSessions[session] ?: return false
    val current = card?.takeIf { it.session === open } ?: LiveryEmbedCard(open, onMessage)
    // Swift can't catch what Kotlin throws.
    if (runCatching { current.update(request) }.isFailure) return false
    card = current
    return true
  }
}

/** The catalog in the app's folder [path], as `AndroidBundled` reads one from assets: trusted as the app's own code is. */
private fun bundled(path: String): TemplateRepository.Bundled? {
  val dir = (NSBundle.mainBundle.resourcePath ?: return null).toPath() / path.trim('/')
  val file = dir / Manifest.FILE
  if (!FileSystem.SYSTEM.exists(file)) return null
  val manifest = lazy { TemplateRepository.DefaultJson.decodeFromString(Manifest.serializer(), FileSystem.SYSTEM.read(file) { readUtf8() }) }
  val files by lazy {
    val m = manifest.value
    buildMap {
      m.templates.forEach { put(it.sha256, dir / "${m.blobBase}${it.sha256}.rc") }
      m.assets.forEach { put(it.sha256, dir / "${m.assetBase}${it.fileName}") }
    }
  }
  return TemplateRepository.Bundled({ manifest.value }) { sha256 ->
    withContext(Dispatchers.IO) { files[sha256]?.let { f -> runCatching { FileSystem.SYSTEM.read(f) { readByteString() } }.getOrNull() } }
  }
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun ByteString.data(): NSData {
  val bytes = toByteArray()
  return if (bytes.isEmpty()) NSData() else bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
}

/** `FileBlobStore`, which is the JVM's and Android's, on iOS: files named by hash, written then moved into place. */
private class PathBlobStore(private val dir: Path) : BlobStore {
  init { FileSystem.SYSTEM.createDirectories(dir) }
  private fun f(sha: String): Path {
    require(sha.length == 64 && sha.all { it in '0'..'9' || it in 'a'..'f' }) { "not a sha256: $sha" }
    return dir / "$sha.rc"
  }
  override suspend fun get(sha256: String): ByteString? = withContext(Dispatchers.IO) { read(f(sha256)) }
  override suspend fun put(sha256: String, bytes: ByteString) = withContext(Dispatchers.IO) { write(f(sha256), bytes) }
  override suspend fun delete(sha256: String) = withContext(Dispatchers.IO) { FileSystem.SYSTEM.delete(f(sha256), mustExist = false) }
  override suspend fun keys(): Set<String> = withContext(Dispatchers.IO) {
    FileSystem.SYSTEM.list(dir).map { it.name }.filter { it.endsWith(".rc") }.map { it.removeSuffix(".rc") }.toSet()
  }
}

private class PathKeyValueStore(private val dir: Path) : KeyValueStore {
  init { FileSystem.SYSTEM.createDirectories(dir) }
  private fun f(key: String): Path = dir / key.encodeUtf8().sha256().hex()
  override suspend fun get(key: String): String? = withContext(Dispatchers.IO) { read(f(key))?.utf8() }
  override suspend fun put(key: String, value: String) = withContext(Dispatchers.IO) { write(f(key), value.encodeUtf8()) }
  override suspend fun remove(key: String) = withContext(Dispatchers.IO) { FileSystem.SYSTEM.delete(f(key), mustExist = false) }
}

// iOS may clear the caches folder while the app runs: a file that is gone reads as never written.
private fun read(path: Path): ByteString? = if (FileSystem.SYSTEM.exists(path)) FileSystem.SYSTEM.read(path) { readByteString() } else null

private fun write(target: Path, bytes: ByteString) {
  val tmp = target.parent!! / ".${target.name}.${Random.nextLong().toULong().toString(16)}.tmp"
  try {
    FileSystem.SYSTEM.createDirectories(target.parent!!)
    FileSystem.SYSTEM.write(tmp) { write(bytes) }
    FileSystem.SYSTEM.atomicMove(tmp, target)
  } finally {
    FileSystem.SYSTEM.delete(tmp, mustExist = false)
  }
}
