package ee.schimke.livery.share

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import java.awt.datatransfer.DataFlavor
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class CardSnapshotTest {
  /** A red circle in a 100 × 50 card, blue in its middle; the rest left clear. */
  private fun captured(background: Color = Color.Unspecified, widthPx: Int = 400): BufferedImage {
    lateinit var png: ByteArray
    runComposeUiTest {
      lateinit var snapshot: CardSnapshot
      setContent {
        snapshot = rememberCardSnapshot()
        Box(Modifier.cardSnapshot(snapshot).size(100.dp, 50.dp), contentAlignment = Alignment.Center) {
          Box(Modifier.size(50.dp).clip(CircleShape).background(Color.Red), contentAlignment = Alignment.Center) {
            Box(Modifier.size(10.dp).background(Color.Blue))
          }
        }
      }
      waitForIdle()
      png = runOnIdle { runBlocking { snapshot.capturePng(widthPx, background) } }
    }
    return ImageIO.read(png.inputStream())
  }

  @Test fun aCardIsCapturedAtTheWidthAskedForInItsOwnShape() {
    val image = captured()
    assertEquals(400 to 200, image.width to image.height)
    assertEquals(0xFF0000FF.toInt(), image.getRGB(200, 100))
    assertEquals(0xFFFF0000.toInt(), image.getRGB(150, 100))
    assertEquals(0, image.getRGB(2, 2) ushr 24, "clear where the card drew nothing")
  }

  /** Enlarged pixels would blur the blue square's edge over the eight they grew by. */
  @Test fun aCaptureIsDrawnAtItsSizeNotEnlarged() {
    val image = captured(widthPx = 800)
    val edge = (350..370).map { image.getRGB(it, 200) }
    assertEquals(setOf(0xFFFF0000.toInt(), 0xFF0000FF.toInt()), edge.toSet())
  }

  @Test fun aBackgroundFillsWhatTheCardLeavesClear() {
    assertEquals(0xFFFFFFFF.toInt(), captured(background = Color.White).getRGB(2, 2))
  }

  @Test fun whatReadsIsReadyIsToldOfTheFirstDraw() = runComposeUiTest {
    val seen = mutableListOf<Boolean>()
    setContent {
      val snapshot = rememberCardSnapshot()
      seen += snapshot.isReady
      Box(Modifier.cardSnapshot(snapshot).size(10.dp).background(Color.Red))
    }
    waitForIdle()
    assertEquals(listOf(false, true), seen)
  }

  @Test fun aCaptureHasWhatTheCardShowsNow() = runComposeUiTest {
    var color by mutableStateOf(Color.Red)
    lateinit var snapshot: CardSnapshot
    setContent {
      snapshot = rememberCardSnapshot()
      Box(Modifier.cardSnapshot(snapshot).size(10.dp).background(color))
    }
    waitForIdle()
    color = Color.Green
    waitForIdle()
    val png = runOnIdle { runBlocking { snapshot.capturePng(10) } }
    assertEquals(0xFF00FF00.toInt(), ImageIO.read(png.inputStream()).getRGB(5, 5))
  }

  @Test fun nothingDrawnIsAnError() = runComposeUiTest {
    lateinit var snapshot: CardSnapshot
    setContent { snapshot = rememberCardSnapshot() }
    waitForIdle()
    assertFalse(snapshot.isReady)
    assertFailsWith<IllegalStateException> { runBlocking { snapshot.capture() } }
  }

  @Test fun aTallCardIsHeldToTheLargestPicture() {
    assertEquals(IntSize(1200, 2400), scaledTo(IntSize(300, 600), 1200))
    assertEquals(IntSize(1024, MAX_SIDE_PX), scaledTo(IntSize(300, 1200), 1200))
    assertFailsWith<IllegalArgumentException> { scaledTo(IntSize(1, 1), 0) }
  }

  @Test fun theMessageEndsWithTheLink() {
    assertEquals("A talk\n\nhttps://example.com/1", SharedCard("A talk", "A talk", "https://example.com/1").message)
    assertEquals("https://example.com/1", SharedCard("A talk", "", "https://example.com/1").message)
    assertEquals("A talk", SharedCard("A talk", "A talk").message)
  }

  @Test fun aFileNameIsSafeOnAnyFileSystem() {
    fun name(s: String) = SharedCard("", "", fileName = s).safeFileName
    assertEquals("What-s-new-in-Kotlin-2.4.png", name("What's new in Kotlin 2.4?"))
    assertEquals("etc-passwd.png", name("../../etc/passwd"))
    assertEquals("card.png", name("日本"))
  }

  @Test fun theClipboardOffersThePictureAndTheMessage() {
    val png = java.io.ByteArrayOutputStream().also { ImageIO.write(BufferedImage(3, 2, BufferedImage.TYPE_INT_ARGB), "png", it) }.toByteArray()
    val card = SharedCard("A talk", "A talk", "https://example.com/1", png)
    val image = card.toTransferable(ShareAs.Image)
    assertContentEquals(arrayOf(DataFlavor.imageFlavor, DataFlavor.stringFlavor), image.transferDataFlavors)
    assertEquals(card.message, image.getTransferData(DataFlavor.stringFlavor))
    assertContentEquals(arrayOf(DataFlavor.stringFlavor), card.toTransferable(ShareAs.Link).transferDataFlavors)
  }
}
