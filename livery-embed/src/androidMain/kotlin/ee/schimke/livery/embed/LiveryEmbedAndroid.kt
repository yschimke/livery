package ee.schimke.livery.embed

import android.content.Context
import com.google.crypto.tink.subtle.Ed25519Verify
import ee.schimke.livery.client.AndroidBundled
import ee.schimke.livery.client.Clock
import ee.schimke.livery.client.Crypto
import ee.schimke.livery.client.FileBlobStore
import ee.schimke.livery.client.FileKeyValueStore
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
 * Tink's Ed25519. Before Android 17 the platform has no `KeyFactory` that reads a catalog's public key,
 * although it has a `Signature` from Android 13, so `JavaCrypto` refuses every signature there. An app
 * written in JavaScript or Dart can't be asked to bring one of its own, as Livery's Kotlin API asks.
 */
internal object AndroidCrypto : Crypto {
  override suspend fun verifyEd25519(publicKey: ByteString, message: ByteString, signature: ByteString): Boolean = try {
    Ed25519Verify(publicKey.toByteArray()).verify(signature.toByteArray(), message.toByteArray())
    true
  } catch (_: GeneralSecurityException) {
    false
  } catch (_: IllegalArgumentException) {
    false
  }
}
