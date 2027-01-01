import CryptoKit
import LiveryEmbed
import UIKit

/// JavaScript's calls, forwarded to livery-embed.
@objc(LiveryBridge) public final class LiveryBridge: NSObject {
  private let livery = LiveryEmbedApple(verifier: Ed25519())
  private var unlisten: (() -> Void)?

  @objc public func listen(_ listener: @escaping (Int, String) -> Void) {
    DispatchQueue.main.async { [self] in
      let stop = livery.listen { session, event in listener(session.intValue, event) }
      unlisten = { _ = stop() }
    }
  }

  @objc public func stop() {
    DispatchQueue.main.async { [self] in
      unlisten?()
      unlisten = nil
    }
  }

  @objc public func call(_ method: String, args: String, done: @escaping (String?, String?) -> Void) {
    livery.call(method: method, args: args, done: done)
  }
}

/// CryptoKit's Ed25519, which Kotlin can't reach.
private final class Ed25519: LiveryEmbedVerifier {
  func verify(publicKey: Data, message: Data, signature: Data) -> Bool {
    (try? Curve25519.Signing.PublicKey(rawRepresentation: publicKey))?.isValidSignature(signature, for: message) ?? false
  }
}

/// One card: a Compose view controller kept inside whichever controller shows this view.
@objc(LiveryHostView) public final class LiveryHostView: UIView {
  @objc public var onMessage: ((String) -> Void)?
  private var shown: (Int32, String)?
  private lazy var card = LiveryEmbedCardController { [weak self] message in self?.onMessage?(message) }

  @objc public func show(session: Int32, request: String) {
    if let shown, shown == (session, request) { return }
    shown = (session, request)
    card.update(session: session, request: request)
  }

  /// React Native keeps views to use again: the next card must not start as this one.
  @objc public func recycle() {
    shown = nil
    card.clear()
  }

  override public func didMoveToWindow() {
    super.didMoveToWindow()
    let controller = card.viewController
    if window == nil {
      controller.willMove(toParent: nil)
      controller.view.removeFromSuperview()
      controller.removeFromParent()
    } else if controller.parent == nil, let parent = owner {
      parent.addChild(controller)
      controller.view.frame = bounds
      controller.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
      controller.view.backgroundColor = .clear
      addSubview(controller.view)
      controller.didMove(toParent: parent)
    }
  }

  private var owner: UIViewController? {
    sequence(first: next, next: { $0?.next }).lazy.compactMap { $0 as? UIViewController }.first
  }
}
