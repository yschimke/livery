package ee.schimke.livery.embed

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.ViewGroup.LayoutParams
import android.widget.FrameLayout
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.livery.client.Clock
import ee.schimke.livery.client.MemoryBlobStore
import ee.schimke.livery.client.MemoryKeyValueStore
import ee.schimke.livery.client.JavaCrypto
import ee.schimke.livery.client.TemplateRepository
import ee.schimke.livery.publisher.CatalogBuilder
import ee.schimke.livery.publisher.Layout
import ee.schimke.livery.publisher.build
import java.io.File
import java.security.KeyPairGenerator
import java.security.Signature
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

val LiveryEmbedViewTest by testSuite {
  robolectricTestSuite<LiveryEmbedViewTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35; application = Application::class },
  )

  test("the crypto of a phone agrees with the JDK on a signature") {
    val pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    val raw = pair.public.encoded.takeLast(32).toByteArray().toByteString()
    val message = "a manifest".encodeUtf8()
    val signature = Signature.getInstance("Ed25519").run { initSign(pair.private); update(message.toByteArray()); sign() }.toByteString()
    assertTrue(JavaCrypto.verifyEd25519(raw, message, signature))
    assertTrue(AndroidCrypto.verifyEd25519(raw, message, signature))
    assertFalse(AndroidCrypto.verifyEd25519(raw, "another".encodeUtf8(), signature))
    assertFalse(AndroidCrypto.verifyEd25519(raw, message, ByteString.EMPTY))
    assertFalse(AndroidCrypto.verifyEd25519(ByteString.of(1, 2, 3), message, signature))
  }
}

internal class LiveryEmbedViewTestContent : RobolectricTestSuiteContent({
  testFixture { ViewFixture() } asContextForEach {
    // Both kinds of view in one test: Compose keeps the first Choreographer it sees, and Robolectric
    // gives each test another, so a second test's compositions never get a frame.
    test("cards draw in an activity that has no view owners, and again when they are put back") {
      val session = open()
      val said = listOf(false, true).map { mutableListOf<String>() }
      val views = said.mapIndexed { i, to -> LiveryEmbedView(activity, hostLaysOut = i == 1) { to += it } }
      fun add() = views.forEachIndexed { i, view -> root.addView(view, FrameLayout.LayoutParams(360.dp, 200.dp).apply { topMargin = (i * 200).dp }) }
      add()
      for (view in views) view.update(session, BANNER)
      until({ said }) { said.all { to -> to.any { "\"size\"" in it } && to.any { "\"shown\"" in it } } }
      assertTrue(said.flatten().none { "fallback" in it }, said.toString())

      views.forEach(root::removeView)
      said.forEach { it.clear() }
      add()
      // Too long for the contract: only a composition that runs again can say so.
      for (view in views) view.update(session, BANNER.replace("No ads.", "No ads. ".repeat(20)))
      until({ said }) { said.all { to -> to.any { "fallback" in it && "body" in it } } }
      for (view in views) view.update(session, BANNER)
      until({ said }) { said.all { to -> "shown" in to.last() } }
    }

    test("what can't be drawn is said, never thrown") {
      val view = LiveryEmbedView(activity) { messages += it }
      view.update(-1, BANNER)
      view.update(open(), "{}")
      assertEquals(2, messages.size)
      assertTrue("session -1 is not open" in messages[0], messages[0])
      assertTrue("a contract or a component" in messages[1], messages[1])
    }
  }
})

private const val BANNER = """{"component":"PromoBanner","props":{"headline":"Try Premium","body":"No ads.","cta":"Start trial"}}"""

private class ViewFixture {
  val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()
  val root = FrameLayout(activity).also { activity.setContentView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)) }
  val messages = mutableListOf<String>()
  val Int.dp get() = (this * activity.resources.displayMetrics.density).toInt()

  fun open(): Int {
    val built = CatalogBuilder(now = { 0 }).build(File(System.getProperty("livery.samples")), Layout.Static, serial = 0)
    val bundled = TemplateRepository.Bundled(built.manifest) { sha -> built.files.entries.firstOrNull { sha in it.key }?.value }
    val platform = EmbedPlatform(JavaCrypto, { EmbedPlatform.Stores(MemoryBlobStore(), MemoryKeyValueStore()) }, Clock { 1_000L }, { bundled })
    var id: Int? = null
    LiveryEmbedSessions.call(platform, "open", """{"config":{"catalog":"https://catalog.invalid/","unsigned":true,"bundled":"livery"}}""") { result, error ->
      id = requireNotNull(result) { error.toString() }.toInt()
    }
    until { id != null }
    return id!!
  }

  private val frame = Canvas(Bitmap.createBitmap(360.dp, 400.dp, Bitmap.Config.ARGB_8888))

  /** Runs the main thread, drawing each frame: a device draws what is invalidated, and Robolectric doesn't. */
  fun until(said: () -> Any = { "" }, done: () -> Boolean) {
    val end = System.nanoTime() + 20_000_000_000
    while (!done()) {
      check(System.nanoTime() < end) { "still waiting: ${said()}" }
      shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(16))
      root.draw(frame)
      Thread.sleep(5)
    }
  }
}
