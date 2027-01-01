package ee.schimke.livery.embed

import android.content.Context
import android.os.Build
import com.google.crypto.tink.subtle.Ed25519Verify
import ee.schimke.livery.client.AndroidBundled
import ee.schimke.livery.client.Clock
import ee.schimke.livery.client.Crypto
import ee.schimke.livery.client.FileBlobStore
import ee.schimke.livery.client.FileKeyValueStore
import ee.schimke.livery.client.JavaCrypto
import ee.schimke.livery.client.LocalFetcher
import java.io.File
import java.security.GeneralSecurityException
import okio.ByteString
import okio.buffer
import okio.source

/** An [EmbedPlatform] on Android: files in the app's cache, and catalogs from its assets. */
fun liveryEmbedPlatform(context: Context): EmbedPlatform {
  val app = context.applicationContext
  return EmbedPlatform(
    crypto = AndroidCrypto,
    stores = { name ->
      val dir = File(app.cacheDir, "livery/$name")
      EmbedPlatform.Stores(FileBlobStore(File(dir, "blobs")), FileKeyValueStore(File(dir, "values")))
    },
    clock = Clock(System::currentTimeMillis),
    bundled = { path -> AndroidBundled.fromAssets(app, path) },
    local = LocalFetcher(assets = { path -> app.assets.open(path).use { it.source().buffer().readByteString() } }),
  )
}

/**
 * The platform's Ed25519 from Android 13, and Tink's before it. An app written in JavaScript or Dart
 * can't be asked to bring one of its own, as Livery's Kotlin API asks.
 */
internal object AndroidCrypto : Crypto {
  override suspend fun verifyEd25519(publicKey: ByteString, message: ByteString, signature: ByteString): Boolean =
    if (Build.VERSION.SDK_INT >= 33) JavaCrypto.verifyEd25519(publicKey, message, signature) else tink(publicKey, message, signature)

  fun tink(publicKey: ByteString, message: ByteString, signature: ByteString): Boolean = try {
    Ed25519Verify(publicKey.toByteArray()).verify(signature.toByteArray(), message.toByteArray())
    true
  } catch (_: GeneralSecurityException) {
    false
  } catch (_: IllegalArgumentException) {
    false
  }
}
