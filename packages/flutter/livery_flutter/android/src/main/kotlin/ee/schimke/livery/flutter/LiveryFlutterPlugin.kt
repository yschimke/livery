package ee.schimke.livery.flutter

import android.content.Context
import ee.schimke.livery.embed.EmbedPlatform
import ee.schimke.livery.embed.LiveryEmbedSessions
import ee.schimke.livery.embed.LiveryEmbedView
import ee.schimke.livery.embed.liveryEmbedPlatform
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformView
import io.flutter.plugin.platform.PlatformViewFactory

/** Forwards Dart's calls to livery-embed, and its events and cards back. */
class LiveryFlutterPlugin : FlutterPlugin, MethodChannel.MethodCallHandler {
  private var channel: MethodChannel? = null
  private lateinit var platform: EmbedPlatform
  private val listener = { session: Int, event: String -> channel?.invokeMethod("event", listOf(session, event)) ?: Unit }

  override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
    platform = liveryEmbedPlatform(binding.applicationContext)
    channel = MethodChannel(binding.binaryMessenger, CHANNEL).also { it.setMethodCallHandler(this) }
    LiveryEmbedSessions.listen(listener)
    binding.platformViewRegistry.registerViewFactory("$CHANNEL/card", CardFactory(binding.binaryMessenger))
  }

  override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
    LiveryEmbedSessions.unlisten(listener)
    channel?.setMethodCallHandler(null)
    channel = null
  }

  override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
    if (call.method != "call") return result.notImplemented()
    val (method, args) = call.arguments<List<String>>()!!
    LiveryEmbedSessions.call(platform, method, args) { answer, error ->
      if (error != null) result.error("livery", error, null) else result.success(answer)
    }
  }

  private companion object {
    const val CHANNEL = "ee.schimke.livery"
  }
}

private class CardFactory(private val messenger: BinaryMessenger) : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
  override fun create(context: Context, viewId: Int, args: Any?): PlatformView = CardView(context, MethodChannel(messenger, "ee.schimke.livery/card/$viewId"))
}

private class CardView(context: Context, private val channel: MethodChannel) : PlatformView {
  private val card = LiveryEmbedView(context) { message -> channel.invokeMethod("message", message) }

  init {
    channel.setMethodCallHandler { call, result ->
      if (call.method != "update") return@setMethodCallHandler result.notImplemented()
      val (session, request) = call.arguments<List<Any>>()!!
      card.update(session as Int, request as String)
      result.success(null)
    }
  }

  override fun getView() = card

  override fun dispose() {
    channel.setMethodCallHandler(null)
    card.dispose()
  }
}
