package ee.schimke.livery.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * A card whose player stopped drawing its document: rc-players' Compose player stops a frame it
 * can't finish (past its operation budget, a value it can't use) and reports it, rather than
 * failing the app's draw. [reason] says what; [cause] is what the player caught, if anything.
 */
class CardFailure(
  val designId: String,
  val sha256: String,
  val reason: String,
  val cause: Throwable?,
)

/**
 * What a card does when its player reports a [CardFailure] ([LiveryHost.failurePolicy]). Every
 * policy sends the host's events one `Error` per template and process, its `detail` starting with
 * [FAILURE_DETAIL_PREFIX]. Only failures the player reports are covered: an exception from
 * Livery's own code, the app's fallback or a player that throws still fails the app, and the crash
 * guard ([ee.schimke.livery.client.CrashGuard]) draws the fallback for it from the next launch.
 */
sealed interface CardFailurePolicy {
  /**
   * Throws the player's exception from the frame that failed, as AndroidX's player would: the app
   * crashes, and the crash report has the document's stack trace. The default, so a broken
   * template is found at once; the crash guard then keeps it off the next launch.
   */
  data object Crash : CardFailurePolicy

  /**
   * The template can't play for the rest of the process: its slots draw the app's fallback (outside
   * a slot, nothing), as for a document that fails to prepare. For release builds that would rather
   * show the app's own card than a crash.
   */
  data object Fallback : CardFailurePolicy

  /**
   * Draws [content] in the card's place, with what failed: for internal testers, who should see a
   * broken template without losing the app. By default a warning sign with the design and reason.
   */
  class Warning(val content: @Composable (CardFailure) -> Unit = { DefaultCardWarning(it) }) : CardFailurePolicy

  companion object {
    /** The start of the `detail` of the `Error` event for a [CardFailure]. */
    const val FAILURE_DETAIL_PREFIX = "playback:"
  }
}

/** [CardFailurePolicy.Warning]'s default: a warning sign, the design and what failed. */
@Composable
fun DefaultCardWarning(failure: CardFailure) {
  val text = "\u26A0 ${failure.designId}: ${failure.reason}"
  Box(
    Modifier.fillMaxWidth()
      .background(Color(0xFFFFF4CE))
      .padding(12.dp)
      .semantics { contentDescription = "Livery card failed. $text" },
  ) {
    BasicText(text, style = TextStyle(color = Color(0xFF5C3C00), fontSize = 14.sp))
  }
}
