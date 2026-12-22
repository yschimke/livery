package ee.schimke.livery.widgets.wear.smoke

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.util.Log
import androidx.compose.remote.creation.compose.layout.RemoteText
import androidx.compose.remote.creation.compose.state.rs
import androidx.glance.wear.AssociateWithGlanceWearWidget
import androidx.glance.wear.GlanceWearWidgetService
import androidx.glance.wear.WearWidgetBrush
import androidx.glance.wear.WearWidgetData
import androidx.glance.wear.WearWidgetDocument
import ee.schimke.livery.client.BindResult
import ee.schimke.livery.client.Clock
import ee.schimke.livery.client.ContractBinder
import ee.schimke.livery.client.FetchResult
import ee.schimke.livery.client.Fetcher
import ee.schimke.livery.client.ImageResolver
import ee.schimke.livery.client.JavaCrypto
import ee.schimke.livery.client.LoadedTemplate
import ee.schimke.livery.client.MemoryBlobStore
import ee.schimke.livery.client.MemoryKeyValueStore
import ee.schimke.livery.client.PlanResult
import ee.schimke.livery.protocol.PlayerCapabilities
import ee.schimke.livery.client.RedirectingFetcher
import ee.schimke.livery.client.RenderPlan
import ee.schimke.livery.client.StaticSource
import ee.schimke.livery.client.TemplateRepository
import ee.schimke.livery.client.TrustPolicy
import ee.schimke.livery.instantiate.WidgetTap
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.protocol.TemplateEntry
import ee.schimke.livery.widgets.wear.LiveryWearWidget
import ee.schimke.livery.widgets.wear.WearWidgetSlot
import java.io.ByteArrayOutputStream
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.toByteString

/** What `scripts/wear-smoke.py` looks for in the log. */
internal const val TAG = "LiverySmoke"

/** `samples/wear`'s rows from the app's assets, with a red picture for each avatar. */
class RowsWidget : LiveryWearWidget() {
  override suspend fun plan(context: Context, slot: WearWidgetSlot): PlanResult {
    val f = slot.frame
    Log.i(TAG, "plan ${f.type} ${f.widthDp}x${f.heightDp} padding ${f.horizontalPaddingDp}x${f.verticalPaddingDp} radius ${f.cornerRadiusDp}")
    val contract = Json { ignoreUnknownKeys = true }.decodeFromString(Contract.serializer(), context.assets.open("rows.json").use { it.readBytes().decodeToString() })
    val template = context.assets.open("rows.rc").use { it.readBytes() }.toByteString()
    val target = Target(Surfaces.WEAR_WIDGET, 7, container = WearWidgetSlot.CONTAINER_LARGE)
    val bound = when (val r = ContractBinder.bind(contract, contract.examples.getValue("default"))) {
      is BindResult.Ok -> r.bindings
      is BindResult.Invalid -> return PlanResult.Fallback("the example doesn't bind")
    }
    val entry = TemplateEntry(template.sha256().hex(), template.size.toLong(), "rows", contract.ref, target)
    return PlanResult.Ready(RenderPlan(LoadedTemplate(entry, null, template, LoadedTemplate.Origin.Bundled, contract), contract, bound))
  }

  override fun images(context: Context): ImageResolver {
    val none = Fetcher { _, _ -> error("no network") }
    val repository = TemplateRepository(
      StaticSource("https://catalog.example/"), none, JavaCrypto, TrustPolicy.AllowUnsigned, MemoryBlobStore(), MemoryKeyValueStore(), Clock { System.currentTimeMillis() },
      listOf(PlayerCapabilities(Surfaces.WEAR_WIDGET, 7, setOf(PROFILE))),
    )
    val offline = object : RedirectingFetcher {
      override suspend fun get(url: String, etag: String?): FetchResult = error("no network")
      override suspend fun get(url: String, etag: String?, maxBytes: Long, allowRedirect: (String) -> Boolean): FetchResult = error("no network")
    }
    val red = ByteArrayOutputStream().also { out ->
      Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(AndroidColor.RED) }.compress(Bitmap.CompressFormat.PNG, 100, out)
    }.toByteArray().toByteString()
    return ImageResolver(repository, offline, JavaCrypto, app = { _, _, _ -> red })
  }

  override fun tapIntent(context: Context, instanceId: Int, index: Int, tap: WidgetTap): PendingIntent =
    PendingIntent.getBroadcast(
      context, index, Intent(context, TapReceiver::class.java).setAction(tap.action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

  override fun fallback(context: Context, slot: WearWidgetSlot, reason: String): WearWidgetData {
    Log.e(TAG, "fallback: $reason")
    return WearWidgetDocument(WearWidgetBrush.Companion) { RemoteText("Fallback".rs) }
  }
}

@AssociateWithGlanceWearWidget(RowsWidget::class)
class RowsWidgetService : GlanceWearWidgetService() {
  override val widget = RowsWidget()
}

class TapReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    Log.i(TAG, "tap ${intent.action}")
  }
}
