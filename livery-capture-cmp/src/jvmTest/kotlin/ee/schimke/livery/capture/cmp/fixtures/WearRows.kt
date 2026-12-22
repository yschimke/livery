package ee.schimke.livery.capture.cmp.fixtures

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import ee.schimke.composeai.rccreation.compose.capture.RemoteDensity
import ee.schimke.composeai.rccreation.compose.layout.RemoteAlignment
import ee.schimke.composeai.rccreation.compose.layout.RemoteArrangement
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.layout.RemoteColumn
import ee.schimke.composeai.rccreation.compose.layout.RemoteComposable
import ee.schimke.composeai.rccreation.compose.layout.RemoteContentScale
import ee.schimke.composeai.rccreation.compose.layout.RemoteImage
import ee.schimke.composeai.rccreation.compose.layout.RemoteRow
import ee.schimke.composeai.rccreation.compose.layout.RemoteText
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.background
import ee.schimke.composeai.rccreation.compose.modifier.clickable
import ee.schimke.composeai.rccreation.compose.modifier.clip
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxSize
import ee.schimke.composeai.rccreation.compose.modifier.padding
import ee.schimke.composeai.rccreation.compose.modifier.size
import ee.schimke.composeai.rccreation.compose.modifier.visibility
import ee.schimke.composeai.rccreation.compose.shapes.RemoteRoundedCornerShape
import ee.schimke.composeai.rccreation.compose.state.RemoteConfiguration
import ee.schimke.composeai.rccreation.compose.state.RemoteDp
import ee.schimke.composeai.rccreation.compose.state.RemoteFloat
import ee.schimke.composeai.rccreation.compose.state.rememberRemoteImageBitmap
import ee.schimke.composeai.rccreation.compose.state.rc
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rccreation.compose.state.rf
import ee.schimke.composeai.rccreation.compose.state.rsp
import ee.schimke.composeai.rccreation.compose.text.RemoteTextOverflow
import ee.schimke.composeai.rcwidget.RcWearContainer
import ee.schimke.livery.capture.cmp.LiveryValues

/** What a [WearRows] gets wrong, or draws besides its rows. */
enum class WearRowsVariant { Sound, ClippedLabel, EdgeAvatar, Artwork, EdgeAvatarOverArtwork }

private const val ROWS = 3
private const val ROW_SP = 30f
private const val GAP_DP = 2f

/** A picture the design names itself, not the data: it may cross the edge. */
private const val ARTWORK = "app:leaf"

/**
 * `samples/wear`'s rows: an avatar, a title and a label each, as many as the container has room
 * for at the user's text size. Room is read from the window the document's header states, as a Wear
 * design has to: nothing else in the profile says how tall its container is.
 */
@Composable
@RemoteComposable
fun WearRows(v: LiveryValues, variant: WearRowsVariant) {
  val side = RemoteDp(RemoteFloat.createNamedRemoteFloat(RcWearContainer.HORIZONTAL_PADDING, RcWearContainer.DEFAULT_PADDING_DP))
  val vertical = RemoteDp(RemoteFloat.createNamedRemoteFloat(RcWearContainer.VERTICAL_PADDING, RcWearContainer.DEFAULT_PADDING_DP))
  val artwork = variant == WearRowsVariant.Artwork || variant == WearRowsVariant.EdgeAvatarOverArtwork
  val edgeAvatar = variant == WearRowsVariant.EdgeAvatar || variant == WearRowsVariant.EdgeAvatarOverArtwork
  val room = (RemoteConfiguration.windowHeight - vertical * 2f).value
  RemoteBox(RemoteModifier.fillMaxSize().background(Color(0xFF272430).rc).clickable(v.action("open"))) {
    if (artwork) {
      RemoteImage(v.image("cover"), null, RemoteModifier.fillMaxSize(), RemoteContentScale.Crop)
      RemoteBox(RemoteModifier.fillMaxSize(), contentAlignment = RemoteAlignment.BottomStart) {
        RemoteImage(rememberRemoteImageBitmap(ARTWORK), null, RemoteModifier.size(24.rdp))
      }
    }
    // The room was measured without this: what the clipped fixture gets wrong.
    val extra = if (variant == WearRowsVariant.ClippedLabel) 12.rdp else 0.rdp
    RemoteColumn(
      RemoteModifier.fillMaxSize().padding(vertical = vertical + extra),
      verticalArrangement = RemoteArrangement.spacedBy(GAP_DP.rdp),
    ) {
      for (i in 0 until ROWS) {
        val needs = RemoteDensity.Host.fontScale * (ROW_SP * (i + 1)).rf + (GAP_DP * i).rf
        val inset = if (edgeAvatar && i == ROWS - 1) 0.rdp else side
        // A row there is no room for is gone (Remote Compose's GONE is 0, VISIBLE 1).
        RemoteRow(
          RemoteModifier.visibility(room.isGreaterThanOrEqualTo(needs).toRemoteInt()).padding(horizontal = inset),
          horizontalArrangement = RemoteArrangement.spacedBy(6.rdp),
          verticalAlignment = RemoteAlignment.CenterVertically,
        ) {
          RemoteImage(v.image("rows.$i.image"), null, RemoteModifier.size(16.rdp).clip(RemoteRoundedCornerShape(8.rdp)), RemoteContentScale.Crop)
          RemoteColumn {
            RemoteText(v.string("rows.$i.title"), color = Color.White.rc, fontSize = 13.rsp, maxLines = 1, overflow = RemoteTextOverflow.Ellipsis)
            RemoteText(v.string("rows.$i.label"), color = Color(0xFFCAC4D0).rc, fontSize = 11.rsp, maxLines = 1)
          }
        }
      }
    }
  }
}

/** The first row's title alone, for a Small container. */
@Composable
@RemoteComposable
fun WearRowsSmall(v: LiveryValues) {
  val side = RemoteDp(RemoteFloat.createNamedRemoteFloat(RcWearContainer.HORIZONTAL_PADDING, RcWearContainer.DEFAULT_PADDING_DP))
  RemoteBox(
    RemoteModifier.fillMaxSize().background(Color(0xFF272430).rc).clickable(v.action("open")).padding(horizontal = side),
    contentAlignment = RemoteAlignment.Center,
  ) {
    RemoteText(v.string("rows.0.title"), color = Color.White.rc, fontSize = 13.rsp, maxLines = 1, overflow = RemoteTextOverflow.Ellipsis)
  }
}
