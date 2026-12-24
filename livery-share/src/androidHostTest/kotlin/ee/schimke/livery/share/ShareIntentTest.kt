package ee.schimke.livery.share

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

@ExtendWith(RobolectricExtension::class)
@Config(sdk = [35], application = Application::class)
class ShareIntentTest {
  private val context: Context get() = RuntimeEnvironment.getApplication()
  private val png = byteArrayOf(1, 2, 3)
  private val card = SharedCard("A talk", "A talk\nRoom 1", "https://example.com/1", png, "a talk")

  /** FileProvider keeps each authority's folders for the process, and Robolectric gives each test its own. */
  @BeforeEach fun forgetFolders() {
    val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null) as MutableMap<*, *>
    cache.clear()
  }

  private fun sent(shareAs: ShareAs, picture: Uri?): Intent {
    val chooser = shareIntent(context, card, shareAs, picture)
    assertEquals(Intent.ACTION_CHOOSER, chooser.action)
    return chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
  }

  @Test fun aPictureIsSentWithItsMessage() {
    val picture = savePicture(context, card.safeFileName, png)
    val send = sent(ShareAs.Image, picture)
    assertEquals("image/png", send.type)
    assertEquals(picture, send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
    assertEquals(card.message, send.getStringExtra(Intent.EXTRA_TEXT))
    assertEquals(picture, send.clipData!!.getItemAt(0).uri)
    assertNotEquals(0, send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
  }

  @Test fun aLinkIsSentAsTextWithThePictureAsItsThumbnail() {
    val picture = savePicture(context, card.safeFileName, png)
    val send = sent(ShareAs.Link, picture)
    assertEquals("text/plain", send.type)
    assertNull(send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
    assertEquals("A talk", send.getStringExtra(Intent.EXTRA_TITLE))
    assertEquals(picture, send.clipData!!.getItemAt(0).uri)
  }

  @Test fun aCardWithoutAPictureIsSentAsText() = assertEquals("text/plain", sent(ShareAs.Image, null).type)

  @Test fun thePictureIsReadThroughTheProvider() {
    val picture = savePicture(context, card.safeFileName, png)
    assertEquals("${context.packageName}.livery.share", picture.authority)
    assertEquals("a-talk.png", picture.lastPathSegment)
    assertContentEquals(png, context.contentResolver.openInputStream(picture)!!.use { it.readBytes() })
  }

  @Test fun aPictureIsKeptForADay() {
    val hour = 60 * 60_000L
    val first = savePicture(context, "first.png", png, nowMillis = hour)
    savePicture(context, "second.png", png, nowMillis = 2 * hour)
    assertContentEquals(png, context.contentResolver.openInputStream(first)!!.use { it.readBytes() })
    savePicture(context, "third.png", png, nowMillis = 48 * hour)
    assertFailsWith<java.io.FileNotFoundException> { context.contentResolver.openInputStream(first) }
  }

  @Test fun onlyAShareFromOutsideAnActivityStartsATask() {
    fun newTask(from: Context) = shareIntent(from, card, ShareAs.Link, null).flags and Intent.FLAG_ACTIVITY_NEW_TASK
    assertNotEquals(0, newTask(context))
    assertEquals(0, newTask(Robolectric.buildActivity(Activity::class.java).get()))
  }
}
