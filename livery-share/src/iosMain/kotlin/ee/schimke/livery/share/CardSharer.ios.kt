package ee.schimke.livery.share

import androidx.compose.runtime.Composable
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSData
import platform.Foundation.NSURL
import platform.Foundation.create
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIImage
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.popoverPresentationController

/** `UIActivityViewController`, over whatever is on screen. */
@Composable actual fun rememberCardSharer(): CardSharer = ActivitySharer

@OptIn(ExperimentalForeignApi::class)
private val ActivitySharer = CardSharer { card, shareAs ->
  val top = topViewController() ?: return@CardSharer ShareResult.Failed
  val image = card.png?.takeIf { shareAs == ShareAs.Image }?.let { UIImage.imageWithData(it.toNSData()) }
  val items = buildList<Any> {
    if (image != null) {
      add(image)
      add(card.message)
    } else {
      if (card.text.isNotBlank()) add(card.text)
      // An item of its own: Messages, Mail and social apps draw the link's preview from it.
      card.url?.let { NSURL.URLWithString(it) }?.let { add(it) }
    }
  }
  val sheet = UIActivityViewController(activityItems = items, applicationActivities = null)
  // On an iPad the sheet is a popover, which crashes without an anchor: the middle of the screen.
  sheet.popoverPresentationController?.let { popover ->
    popover.sourceView = top.view
    popover.sourceRect = top.view.bounds.useContents { CGRectMake(size.width / 2, size.height / 2, 0.0, 0.0) }
    popover.permittedArrowDirections = 0u
  }
  top.presentViewController(sheet, animated = true, completion = null)
  ShareResult.Opened
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun ByteArray.toNSData(): NSData =
  if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

private fun topViewController(): UIViewController? {
  val window = UIApplication.sharedApplication.windows.filterIsInstance<UIWindow>().let { all -> all.firstOrNull { it.isKeyWindow() } ?: all.firstOrNull() }
  var top = window?.rootViewController
  while (top?.presentedViewController != null) top = top.presentedViewController
  return top
}
