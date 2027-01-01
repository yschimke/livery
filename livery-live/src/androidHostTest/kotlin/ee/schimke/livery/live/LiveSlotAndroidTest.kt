package ee.schimke.livery.live

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import java.time.Duration
import kotlin.test.assertEquals
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

val LiveSlotAndroidTest by testSuite {
  robolectricTestSuite<LiveSlotAndroidTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35; application = Application::class },
  )
}

internal class LiveSlotAndroidTestContent : RobolectricTestSuiteContent({
  // One test: Compose keeps the first Choreographer it sees, and Robolectric gives each test another.
  test("a live template draws on Android, follows its data, and sends a row's action to the app") {
    val app = App()
    fun show(vararg talks: Talk) = app.data.show(dataset(talks.toList()))
    val a = Talk("a", "Ada")
    val b = Talk("b", "Bob")
    app.onStar = { id -> show(a, b.copy(starred = id == "b")) }
    show(a, b)
    val screen = Screen(app)
    screen.shows("Today", "Ada", "off", "0", "Bob", "off", "0")
    screen.tap(0)
    screen.shows("Today", "Ada", "off", "1", "Bob", "off", "0")
    screen.tap(3)
    screen.shows("Today", "Ada", "off", "1", "Bob", "on", "0")
    assertEquals(listOf(mapOf("id" to "b")), app.starred.toList())
    show(b, a, Talk("c", "Cyd"))
    screen.shows("Today", "Bob", "off", "0", "Ada", "off", "1", "Cyd", "off", "0")
  }
})

private class Screen(app: App) {
  private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get().apply { setContent { app.Screen() } }
  private val root = activity.window.decorView
  private val frame = Canvas(Bitmap.createBitmap(720, 1280, Bitmap.Config.ARGB_8888))

  private fun nodes(): List<SemanticsNode> {
    fun View.compose(): RootForTest? = this as? RootForTest ?: (this as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { g.getChildAt(it).compose() } }
    fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }
    return root.compose()?.semanticsOwner?.unmergedRootSemanticsNode?.all().orEmpty().sortedBy { it.boundsInRoot.top }
  }

  private fun texts() = nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString("") }.filter { it.isNotEmpty() }

  /** Runs the main thread, drawing each frame, until the screen reads [texts]: Robolectric draws nothing by itself. */
  fun shows(vararg texts: String) {
    val end = System.nanoTime() + 20_000_000_000
    while (texts() != texts.toList() && System.nanoTime() < end) {
      shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
      root.draw(frame)
      Thread.sleep(5)
    }
    assertEquals(texts.toList(), texts())
  }

  /** Taps the [index]th thing that can be tapped: a talk's name, then its star. */
  fun tap(index: Int) {
    nodes().mapNotNull { it.config.getOrNull(SemanticsActions.OnClick) }[index].action!!.invoke()
  }
}
