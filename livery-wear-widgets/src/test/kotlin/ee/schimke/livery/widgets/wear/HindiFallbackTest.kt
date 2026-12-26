package ee.schimke.livery.widgets.wear

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import java.io.File
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue
import org.robolectric.Robolectric

/**
 * Hindi in a catalog's own font on Android, against the system's. A desktop preview showed boxes for
 * Hindi in a design whose font has no Devanagari. Here, with Android's text stack and its own fonts,
 * the same kind of font falls back to the system's Devanagari, letter for letter: the boxes were
 * what the desktop had to fall back to, not the font, the player or the design.
 */
val HindiFallbackTest by testSuite {
  robolectricTestSuite<HindiFallbackTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35; qualifiers = "w240dp-h240dp-round-xhdpi" },
  )
}

internal class HindiFallbackTestContent : RobolectricTestSuiteContent({
  test("a font without devanagari falls back to the systems") {
    val latin = FontFamily(Font(File(fonts, "Roboto-Latin.ttf")))
    val own = FontFamily(Font(File(fonts, "NotoSansDevanagari.ttf")))
    val hindi = "उद्घाटन"
    val boxes = ink("\u0378\u0379\u0380", latin) // unassigned: no font has them
    val fallback = ink(hindi, latin)
    assertContentEquals(ink(hindi, FontFamily.Default), fallback)
    assertTrue(!fallback.contentEquals(boxes) && !ink(hindi, own).contentEquals(boxes))
  }
})

private val fonts = File("../livery-render/src/jvmTest/fonts")

private fun view(activity: ComponentActivity, text: String, family: FontFamily): View =
  ComposeView(activity).apply { setContent { BasicText(text, style = TextStyle(color = Color.Black, fontSize = 24.sp, fontFamily = family)) } }

/** The ink of [text] in [family], cut to its bounds: a font's own line height moves it, and nothing else. */
private fun ink(text: String, family: FontFamily): IntArray {
  val bitmap = Bitmap.createBitmap(480, 160, Bitmap.Config.ARGB_8888)
  val controller = Robolectric.buildActivity(ComponentActivity::class.java).create()
  val view = view(controller.get(), text, family)
  controller.get().setContentView(view)
  controller.start().resume().visible()
  view.measure(View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(160, View.MeasureSpec.EXACTLY))
  view.layout(0, 0, 480, 160)
  view.draw(Canvas(bitmap))
  controller.pause().stop().destroy()
  val drawn = (0 until 160).flatMap { y -> (0 until 480).filter { bitmap.getPixel(it, y) ushr 24 > 0 }.map { it to y } }
  assertTrue(drawn.isNotEmpty(), "\"$text\" is drawn")
  val (left, right) = drawn.minOf { it.first } to drawn.maxOf { it.first }
  val (top, bottom) = drawn.minOf { it.second } to drawn.maxOf { it.second }
  return IntArray((right - left + 1) * (bottom - top + 1)).also { bitmap.getPixels(it, 0, right - left + 1, left, top, right - left + 1, bottom - top + 1) }
}
