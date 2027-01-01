package ee.schimke.livery.reactnative

import android.widget.FrameLayout
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.WritableMap
import com.facebook.react.module.annotations.ReactModule
import com.facebook.react.uimanager.SimpleViewManager
import com.facebook.react.uimanager.ThemedReactContext
import com.facebook.react.uimanager.UIManagerHelper
import com.facebook.react.uimanager.ViewManagerDelegate
import com.facebook.react.uimanager.events.Event
import com.facebook.react.viewmanagers.LiveryViewManagerDelegate
import com.facebook.react.viewmanagers.LiveryViewManagerInterface
import ee.schimke.livery.embed.LiveryEmbedView

@ReactModule(name = LiveryViewManager.NAME)
class LiveryViewManager : SimpleViewManager<LiveryReactView>(), LiveryViewManagerInterface<LiveryReactView> {
  private val delegate = LiveryViewManagerDelegate(this)

  override fun getDelegate(): ViewManagerDelegate<LiveryReactView> = delegate

  override fun getName() = NAME

  override fun createViewInstance(context: ThemedReactContext) = LiveryReactView(context)

  override fun setSession(view: LiveryReactView, value: Int) { view.session = value }

  override fun setRequest(view: LiveryReactView, value: String?) { view.request = value }

  override fun onAfterUpdateTransaction(view: LiveryReactView) {
    super.onAfterUpdateTransaction(view)
    view.show()
  }

  override fun onDropViewInstance(view: LiveryReactView) {
    view.card.dispose()
    super.onDropViewInstance(view)
  }

  override fun getExportedCustomDirectEventTypeConstants(): Map<String, Any> =
    mapOf(MessageEvent.NAME to mapOf("registrationName" to "onLiveryMessage"))

  companion object {
    const val NAME = "LiveryView"
  }
}

/** A [LiveryEmbedView] with React Native's props and events. */
class LiveryReactView(private val context: ThemedReactContext) : FrameLayout(context) {
  internal var session = 0
  internal var request: String? = null
  private var shown: Pair<Int, String>? = null
  internal val card = LiveryEmbedView(context, hostLaysOut = true) { message ->
    UIManagerHelper.getEventDispatcherForReactTag(context, id)?.dispatchEvent(MessageEvent(UIManagerHelper.getSurfaceId(this), id, message))
  }

  init { addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)) }

  internal fun show() {
    val next = session to (request ?: return)
    if (next == shown) return
    shown = next
    card.update(next.first, next.second)
  }
}

private class MessageEvent(surfaceId: Int, viewId: Int, private val message: String) : Event<MessageEvent>(surfaceId, viewId) {
  override fun getEventName() = NAME

  override fun getEventData(): WritableMap = Arguments.createMap().apply { putString("message", message) }

  // Each message is news: never only the last of a frame's.
  override fun canCoalesce() = false

  companion object {
    const val NAME = "topLiveryMessage"
  }
}
