package ee.schimke.livery.embed

import android.content.Context
import ee.schimke.livery.client.AndroidBundled
import ee.schimke.livery.client.Clock
import ee.schimke.livery.client.FileBlobStore
import ee.schimke.livery.client.FileKeyValueStore
import ee.schimke.livery.client.JavaCrypto
import ee.schimke.livery.client.LocalFetcher
import java.io.File
import okio.buffer
import okio.source

/** An [EmbedPlatform] on Android: files in the app's cache, and catalogs from its assets. */
fun liveryEmbedPlatform(context: Context): EmbedPlatform {
  val app = context.applicationContext
  return EmbedPlatform(
    crypto = JavaCrypto,
    stores = { name ->
      val dir = File(app.cacheDir, "livery/$name")
      EmbedPlatform.Stores(FileBlobStore(File(dir, "blobs")), FileKeyValueStore(File(dir, "values")))
    },
    clock = Clock(System::currentTimeMillis),
    bundled = { path -> AndroidBundled.fromAssets(app, path) },
    local = LocalFetcher(assets = { path -> app.assets.open(path).use { it.source().buffer().readByteString() } }),
  )
}
