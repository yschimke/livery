package ee.schimke.livery.share

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Android's Sharesheet, with the picture read through [LiveryShareProvider]. */
@Composable actual fun rememberCardSharer(): CardSharer {
  val context = LocalContext.current
  return remember(context) {
    CardSharer { card, shareAs ->
      try {
        val picture = card.png?.let { withContext(Dispatchers.IO) { savePicture(context, card.safeFileName, it) } }
        context.startActivity(shareIntent(context, card, shareAs, picture))
        ShareResult.Opened
      } catch (_: IOException) {
        ShareResult.Failed
      } catch (_: ActivityNotFoundException) {
        ShareResult.Failed
      }
    }
  }
}

/** The provider the shared pictures are read through: only this module's own folder of the cache. */
class LiveryShareProvider : FileProvider()

/**
 * The Sharesheet for [card]. The picture is the stream of an [ShareAs.Image] share, with the message
 * as its text; for a [ShareAs.Link] it is only the thumbnail of the Sharesheet's own preview (the
 * `ClipData`), and what is sent is text, so the receiving app draws the link's preview.
 */
internal fun shareIntent(context: Context, card: SharedCard, shareAs: ShareAs, picture: Uri?): Intent {
  val send = Intent(Intent.ACTION_SEND).apply {
    putExtra(Intent.EXTRA_TITLE, card.title)
    putExtra(Intent.EXTRA_SUBJECT, card.title)
    putExtra(Intent.EXTRA_TEXT, card.message)
    type = "text/plain"
    if (picture != null) {
      if (shareAs == ShareAs.Image) {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, picture)
      }
      // What the read permission below covers, for the Sharesheet's preview and the app picked.
      clipData = ClipData.newRawUri(null, picture)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
  }
  return Intent.createChooser(send, null).apply {
    if (context.activity() == null) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  }
}

/**
 * Writes [png] where [LiveryShareProvider] serves it. Each share has a folder of its own, so the
 * app picked last time still reads what it was given; those over a day old go.
 */
internal fun savePicture(context: Context, name: String, png: ByteArray, nowMillis: Long = System.currentTimeMillis()): Uri {
  val root = File(context.cacheDir, "livery-share")
  root.listFiles()?.filter { nowMillis - (it.name.toLongOrNull() ?: 0) > KEEP_MILLIS }?.forEach { it.deleteRecursively() }
  val folder = File(root, nowMillis.toString())
  if (!folder.isDirectory && !folder.mkdirs()) throw IOException("cannot create $folder")
  val file = File(folder, name)
  file.writeBytes(png)
  return FileProvider.getUriForFile(context, "${context.packageName}.livery.share", file)
}

private const val KEEP_MILLIS = 24 * 60 * 60_000L

private tailrec fun Context.activity(): Activity? = when (this) {
  is Activity -> this
  is android.content.ContextWrapper -> baseContext.activity()
  else -> null
}

internal actual suspend fun encodePng(image: ImageBitmap): ByteArray = withContext(Dispatchers.Default) {
  ByteArrayOutputStream().also { out ->
    check(image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, out)) { "PNG encoding failed" }
  }.toByteArray()
}
