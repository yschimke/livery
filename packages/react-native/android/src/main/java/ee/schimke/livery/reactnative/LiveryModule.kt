package ee.schimke.livery.reactnative

import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.UiThreadUtil
import ee.schimke.livery.embed.LiveryEmbedSessions
import ee.schimke.livery.embed.liveryEmbedPlatform

/** Forwards JavaScript's calls to livery-embed, and its events back. */
class LiveryModule(reactContext: ReactApplicationContext) : NativeLiverySpec(reactContext) {
  private val platform by lazy { liveryEmbedPlatform(reactApplicationContext) }
  private val listener = { session: Int, event: String ->
    emitOnLiveryEvent(Arguments.createMap().apply { putInt("session", session); putString("event", event) })
  }

  override fun initialize() {
    super.initialize()
    UiThreadUtil.runOnUiThread { LiveryEmbedSessions.listen(listener) }
  }

  override fun invalidate() {
    UiThreadUtil.runOnUiThread { LiveryEmbedSessions.unlisten(listener) }
    super.invalidate()
  }

  override fun call(method: String, args: String, promise: Promise) =
    LiveryEmbedSessions.call(platform, method, args) { result, error ->
      if (error != null) promise.reject("livery", error) else promise.resolve(result)
    }

  companion object {
    const val NAME = NativeLiverySpec.NAME
  }
}
