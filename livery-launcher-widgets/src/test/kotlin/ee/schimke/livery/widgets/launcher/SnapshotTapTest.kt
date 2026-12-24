package ee.schimke.livery.widgets.launcher

import android.content.Context
import ee.schimke.composeai.rcwidget.launcher.RcPlatformWidgets
import ee.schimke.livery.instantiate.WidgetTap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

@ExtendWith(RobolectricExtension::class)
@Config(sdk = [35])
class SnapshotTapTest {
  private val context: Context = RuntimeEnvironment.getApplication()

  private class Provider : LiveryLauncherWidgetProvider() {
    override suspend fun plan(context: Context, slot: WidgetSlot) = error("unused")
    override fun images(context: Context) = error("unused")
    override suspend fun onTap(context: Context, widgetId: Int, tap: WidgetTap) = Unit
    override fun tapIntent(context: Context, widgetId: Int, actionId: Int, action: String) =
      super.tapIntent(context, widgetId, actionId, "custom")
    fun snapshot(context: Context, args: String?, region: Int) =
      snapshotTapIntent(context, 12, 4, "open", args, region)
  }

  @Test fun separateRowsCanEmitTheSameAction() {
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

  @Test fun plainTapKeepsTheProvidersCustomIntent() {
    val intent = Provider().snapshot(context, null, 0)
    assertEquals("custom", RcPlatformWidgets.tapOf(shadowOf(intent).savedIntent)?.staticPayload)
    assertFailsWith<IllegalArgumentException> { Provider().snapshot(context, "{", 1) }
  }
}
