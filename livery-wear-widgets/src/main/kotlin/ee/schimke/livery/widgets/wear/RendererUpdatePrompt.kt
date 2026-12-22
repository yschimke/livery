@file:Suppress("RestrictedApi", "RestrictedApiAndroidX")

package ee.schimke.livery.widgets.wear

import android.content.Context
import androidx.compose.remote.creation.compose.layout.RemoteAlignment
import androidx.compose.remote.creation.compose.layout.RemoteArrangement
import androidx.compose.remote.creation.compose.layout.RemoteColumn
import androidx.compose.remote.creation.compose.layout.RemoteText
import androidx.compose.remote.creation.compose.modifier.RemoteModifier
import androidx.compose.remote.creation.compose.modifier.fillMaxSize
import androidx.compose.remote.creation.compose.modifier.fillMaxWidth
import androidx.compose.remote.creation.compose.state.rc
import androidx.compose.remote.creation.compose.state.rs
import androidx.compose.remote.creation.compose.state.rsp
import androidx.compose.remote.creation.compose.text.RemoteFontWeight
import androidx.compose.remote.creation.compose.text.RemoteTextAlign
import androidx.compose.ui.graphics.Color
import androidx.glance.wear.WearWidgetBrush
import androidx.glance.wear.WearWidgetData
import androidx.glance.wear.WearWidgetDocument
import androidx.glance.wear.color
import ee.schimke.composeai.rcwidget.RcWearContainerType
import ee.schimke.composeai.rcwidget.RcWearFrame

/** The default [LiveryWearWidget.rendererUpdateNeeded]: two texts on a dark fill, all of it operations any renderer has. */
internal object RendererUpdatePrompt {
  private val FILL = Color(0xFF2B2A2E)
  private val WARNING = Color(0xFFFFD28A)
  private const val HEADING_MIN_DP = 110f

  fun widget(context: Context, frame: RcWearFrame): WearWidgetData {
    val title = context.getString(R.string.livery_wear_update_title)
    val text = context.getString(R.string.livery_wear_update_text)
    // What to do matters more than a heading, which a small or a narrow container (a Galaxy
    // Watch's large one leaves 90 dp) has no room for.
    val heading = frame.type == RcWearContainerType.LARGE && frame.widthDp - 2 * frame.horizontalPaddingDp >= HEADING_MIN_DP
    return WearWidgetDocument(WearWidgetBrush.color(FILL.rc)) {
      RemoteColumn(
        modifier = RemoteModifier.fillMaxSize(),
        verticalArrangement = RemoteArrangement.Center,
        horizontalAlignment = RemoteAlignment.CenterHorizontally,
      ) {
        if (heading) RemoteText(title.rs, color = WARNING.rc, fontSize = 14.rsp, fontWeight = RemoteFontWeight.Bold, textAlign = RemoteTextAlign.Center, maxLines = 1)
        // The width is filled because the older renderer (1.6.1) cuts the right edge off wrapped text that isn't.
        RemoteText(text.rs, modifier = RemoteModifier.fillMaxWidth(), color = (if (heading) Color.White else WARNING).rc, fontSize = 12.rsp, textAlign = RemoteTextAlign.Center)
      }
    }
  }
}
