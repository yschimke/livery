package ee.schimke.livery.embed

import android.content.Context
import android.content.ContextWrapper
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/**
 * A [LiveryEmbedCard] as an Android view, for a host that isn't a Compose app. [onMessage] gets the
 * card's messages on the main thread; its `size` is how tall the host should make the view.
 *
 * With [hostLaysOut] (React Native) the host sizes its views itself and ignores [requestLayout] from
 * inside them, so the view measures its own content again when it asks.
 */
class LiveryEmbedView(context: Context, private val hostLaysOut: Boolean = false, private val onMessage: (String) -> Unit) : FrameLayout(context) {
  private var card by mutableStateOf<LiveryEmbedCard?>(null)
  private val compose = ComposeView(context)
  private var owner: HostlessOwner? = null
  private var recomposer: Recomposer? = null
  private var layoutPosted = false

  init {
    compose.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
    compose.setContent { card?.Content() }
  }

  /** Draws [request] (an [EmbedRequest] as JSON) with [session]'s catalog; false when that session isn't open. */
  fun update(session: Int, request: String): Boolean {
    val open = LiveryEmbedSessions[session] ?: return false
    val current = card?.takeIf { it.session === open } ?: LiveryEmbedCard(open, onMessage)
    current.update(request)
    card = current
    return true
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    // A plain FlutterActivity is no ComponentActivity: nothing above the view says whose lifecycle
    // and saved state it has, and Compose needs both.
    if (findViewTreeLifecycleOwner() == null || findViewTreeSavedStateRegistryOwner() == null) {
      val mine = HostlessOwner(context.lifecycleOwner()?.lifecycle)
      owner = mine
      setViewTreeLifecycleOwner(mine)
      setViewTreeSavedStateRegistryOwner(mine)
    }
    if (owner != null) {
      // The window's shared recomposer looks for an owner at the top of the window, where there is none.
      recomposer = createLifecycleAwareWindowRecomposer(lifecycle = owner!!.lifecycle).also(compose::setParentCompositionContext)
    }
    addView(compose, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
  }

  override fun onDetachedFromWindow() {
    removeView(compose)
    super.onDetachedFromWindow()
    owner?.let {
      it.end()
      owner = null
      compose.setParentCompositionContext(null)
      recomposer = null
      setViewTreeLifecycleOwner(null)
      setViewTreeSavedStateRegistryOwner(null)
    }
  }

  // Also called from the superclass's constructor, before this class's fields are set.
  override fun requestLayout() {
    super.requestLayout()
    if (!hostLaysOut || layoutPosted) return
    layoutPosted = true
    post {
      layoutPosted = false
      measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
      layout(left, top, right, bottom)
    }
  }

  /** The view won't be shown again. */
  fun dispose() {
    compose.disposeComposition()
    card = null
  }

  private companion object {
    fun Context.lifecycleOwner(): LifecycleOwner? = generateSequence(this) { (it as? ContextWrapper)?.baseContext }.firstNotNullOfOrNull { it as? LifecycleOwner }
  }
}

/** A lifecycle that follows [host]'s, or is resumed while there is none, and saves no state. */
private class HostlessOwner(private val host: Lifecycle?) : SavedStateRegistryOwner {
  private val registry = LifecycleRegistry(this)
  private val saved = SavedStateRegistryController.create(this).apply { performRestore(null as Bundle?) }
  private val follow = LifecycleEventObserver { _, event -> registry.handleLifecycleEvent(event) }

  override val lifecycle: Lifecycle get() = registry
  override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

  init {
    if (host != null) host.addObserver(follow) else registry.currentState = Lifecycle.State.RESUMED
  }

  fun end() {
    host?.removeObserver(follow)
    // One that never started has nothing to end, and may not jump to destroyed.
    if (registry.currentState != Lifecycle.State.INITIALIZED) registry.currentState = Lifecycle.State.DESTROYED
  }
}
