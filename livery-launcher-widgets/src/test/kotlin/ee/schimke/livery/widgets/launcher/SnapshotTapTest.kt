package ee.schimke.livery.widgets.launcher

import android.content.Context
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rcwidget.launcher.RcPlatformWidgets
import ee.schimke.livery.instantiate.WidgetTap
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

val SnapshotTapTest by testSuite {
  robolectricTestSuite<SnapshotTapTestContent>("API 35", testConfig = TestConfig.robolectric { sdk = 35 })
}

internal class SnapshotTapTestContent : RobolectricTestSuiteContent({
  test("separate rows can emit the same action") {
    val provider = Provider()
    val first = provider.snapshot(context, """{"id":"first"}""", 0)
    val second = provider.snapshot(context, """{"id":"second"}""", 1)
    assertNotEquals(first, second)
    for ((intent, id) in listOf(first to "first", second to "second")) {
      val tap = checkNotNull(RcPlatformWidgets.tapOf(shadowOf(intent).savedIntent))
      assertEquals(12, tap.widgetId)
      assertEquals("open", tap.staticPayload)
      assertEquals("""{"id":"$id"}""", tap.metadata?.actionPayload)
    }
  }

  test("plain tap keeps the providers custom intent") {
    val intent = Provider().snapshot(context, null, 0)
    assertEquals("custom", RcPlatformWidgets.tapOf(shadowOf(intent).savedIntent)?.staticPayload)
    assertFailsWith<IllegalArgumentException> { Provider().snapshot(context, "{", 1) }
  }
})

private class Provider : LiveryLauncherWidgetProvider() {
  override suspend fun plan(context: Context, slot: WidgetSlot) = error("unused")
  override fun images(context: Context) = error("unused")
  override suspend fun onTap(context: Context, widgetId: Int, tap: WidgetTap) = Unit
  override fun tapIntent(context: Context, widgetId: Int, actionId: Int, action: String) =
    super.tapIntent(context, widgetId, actionId, "custom")
  fun snapshot(context: Context, args: String?, region: Int) =
    snapshotTapIntent(context, 12, 4, "open", args, region)
}

private val context: Context get() = RuntimeEnvironment.getApplication()
