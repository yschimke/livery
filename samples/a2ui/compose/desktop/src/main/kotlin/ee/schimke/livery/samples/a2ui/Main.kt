package ee.schimke.livery.samples.a2ui

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import java.io.File

fun main() = application {
  val cache = File(System.getProperty("user.home"), ".cache/livery-a2ui-sample")
  Window(::exitApplication, rememberWindowState(size = DpSize(412.dp, 800.dp)), title = "Livery in A2UI") { ConferenceAgentApp(cache) }
}
