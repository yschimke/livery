@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package ee.schimke.livery.share

import androidx.compose.runtime.Composable
import kotlin.io.encoding.Base64
import kotlin.js.Promise
import kotlinx.coroutines.await

/** Web Share where the browser has it (and takes files, for a picture); otherwise the clipboard, and a download of the picture. */
@Composable actual fun rememberCardSharer(): CardSharer = WebSharer

private val WebSharer = CardSharer { card, shareAs ->
  val png = card.png?.takeIf { shareAs == ShareAs.Image }?.let { Base64.encode(it) }
  try {
    val done: JsString = shareInBrowser(card.title, card.text, card.url, card.message, png, card.safeFileName).await()
    if (done.toString() == "opened") ShareResult.Opened else ShareResult.Copied
  } catch (e: kotlin.coroutines.cancellation.CancellationException) {
    throw e
  } catch (_: Throwable) {
    ShareResult.Failed
  }
}

/** Resolves to `opened` or `copied`. A person closing the share sheet (`AbortError`) opened it all the same. */
private fun shareInBrowser(title: String, text: String, url: String?, message: String, pngBase64: String?, fileName: String): Promise<JsString> = js(
  """
  (async () => {
    let file = null;
    if (pngBase64 != null) {
      const bytes = Uint8Array.from(atob(pngBase64), (c) => c.charCodeAt(0));
      file = new File([bytes], fileName, { type: 'image/png' });
    }
    let data = { title: title, text: text };
    if (url != null) data.url = url;
    if (file != null) data = { title: title, text: message, files: [file] };
    if (navigator.share && (file == null || (navigator.canShare && navigator.canShare(data)))) {
      try {
        await navigator.share(data);
        return 'opened';
      } catch (e) {
        if (e.name === 'AbortError') return 'opened';
      }
    }
    if (file != null) {
      const href = URL.createObjectURL(file);
      const link = document.createElement('a');
      link.href = href;
      link.download = fileName;
      link.click();
      setTimeout(() => URL.revokeObjectURL(href), 10000);
    }
    await navigator.clipboard.writeText(message);
    return 'copied';
  })()
  """
)
