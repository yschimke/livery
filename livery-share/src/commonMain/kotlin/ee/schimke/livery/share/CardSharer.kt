package ee.schimke.livery.share

import androidx.compose.runtime.Composable

/**
 * What to share: a link to the thing itself, words that stand on their own where a link isn't
 * drawn, and the card as a picture.
 */
class SharedCard(
  /** What is shared, in a few words: a share sheet's heading, a mail's subject. */
  val title: String,
  /** The message, without the link: [url] is put after it, on a line of its own. */
  val text: String,
  /** Where it opens: an app link, whose page also draws the preview social apps show for it. */
  val url: String? = null,
  /** The card, from [CardSnapshot.capturePng]. */
  val png: ByteArray? = null,
  /** The picture's name where a person sees one (a saved file, a mail's attachment), without `.png`. */
  val fileName: String = "card",
) {
  /** [text] and then [url]: apps look for the link they preview at the end. */
  val message: String get() = listOfNotNull(text.takeIf { it.isNotBlank() }, url).joinToString("\n\n")

  /** [fileName] with only what every file system takes. */
  internal val safeFileName: String
    get() = fileName.replace(UNSAFE, "-").trim('-', '.').take(MAX_FILE_NAME).ifEmpty { "card" } + ".png"

  private companion object {
    val UNSAFE = Regex("[^A-Za-z0-9._-]+")
    const val MAX_FILE_NAME = 60
  }
}

/** Which of a [SharedCard]'s two forms goes out. A receiving app draws one of them, not both. */
enum class ShareAs {
  /**
   * The picture, with the message as its caption. Chats show both; an app that posts only pictures
   * drops the caption, link included, so the card should say what it is by itself.
   */
  Image,

  /**
   * The message and link, as text. Chats and social apps draw the preview the link's page
   * describes; the picture is only the share sheet's own thumbnail, where it has one.
   */
  Link,
}

/** What came of a share. */
enum class ShareResult {
  /** The platform's share sheet is up. What the person does there isn't reported. */
  Opened,

  /** No share sheet here: it is on the clipboard (and in a browser, the picture downloaded). Say so. */
  Copied,

  /** It could not be shared. */
  Failed,
}

/** Shares a [SharedCard] the platform's way: [rememberCardSharer]. */
fun interface CardSharer {
  /** Shares [card] [as] a picture or a link; a card without a picture goes as a link. */
  suspend fun share(card: SharedCard, `as`: ShareAs): ShareResult
}

/**
 * The platform's share sheet on Android and iOS, the browser's (Web Share) on the web, and the
 * clipboard on the desktop and in browsers with no share sheet.
 */
@Composable expect fun rememberCardSharer(): CardSharer
