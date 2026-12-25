package ee.schimke.livery.client

import de.infix.testBalloon.framework.core.testSuite
import okio.ByteString.Companion.toByteString
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

val FileKeyValueStoreTest by testSuite {
  test("keys that differ only in punctuation do not collide") {
    runBlocking {
      val store = FileKeyValueStore(Files.createTempDirectory("kv").toFile())
      store.put("livery/https://cdn.example/a/b/manifest", "one")
      store.put("livery/https://cdn.example/a_b/manifest", "two")
      assertEquals("one", store.get("livery/https://cdn.example/a/b/manifest"))
      assertEquals("two", store.get("livery/https://cdn.example/a_b/manifest"))
    }
  }
}

val AtomicWriteTest by testSuite {
  test("concurrent writes of one blob leave it intact") {
    runBlocking {
      val dir = Files.createTempDirectory("blobs").toFile()
      val store = FileBlobStore(dir)
      val bytes = ByteArray(256 * 1024) { it.toByte() }.toByteString()
      val sha = JavaCrypto.sha256HexBlocking(bytes)
      kotlinx.coroutines.coroutineScope {
        repeat(16) { launch(kotlinx.coroutines.Dispatchers.IO) { store.put(sha, bytes) } }
      }
      assertEquals(bytes, store.get(sha))
      assertEquals(listOf("$sha.rc"), dir.list()!!.toList(), "no temporary files left behind")
    }
  }
}
