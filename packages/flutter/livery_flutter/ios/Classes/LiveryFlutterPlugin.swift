import CryptoKit
import Flutter
import LiveryEmbed
import UIKit

private let channelName = "ee.schimke.livery"

/// Forwards Dart's calls to livery-embed, and its events and cards back.
public final class LiveryFlutterPlugin: NSObject, FlutterPlugin {
  private let livery = LiveryEmbedApple(verifier: Ed25519())
  private var unlisten: (() -> Void)?

  public static func register(with registrar: FlutterPluginRegistrar) {
    let plugin = LiveryFlutterPlugin()
    let channel = FlutterMethodChannel(name: channelName, binaryMessenger: registrar.messenger())
    registrar.addMethodCallDelegate(plugin, channel: channel)
    registrar.register(CardFactory(messenger: registrar.messenger()), withId: "\(channelName)/card")
    let stop = plugin.livery.listen { session, event in
      channel.invokeMethod("event", arguments: [session.intValue, event] as [Any])
    }
    plugin.unlisten = { _ = stop() }
  }

  public func detachFromEngine(for registrar: FlutterPluginRegistrar) {
    unlisten?()
    unlisten = nil
  }

  public func handle(_ call: FlutterMethodCall, result: @escaping FlutterResult) {
    guard call.method == "call", let arguments = call.arguments as? [String], arguments.count == 2 else {
      return result(FlutterMethodNotImplemented)
    }
    livery.call(method: arguments[0], args: arguments[1]) { answer, error in
      result(error.map { FlutterError(code: "livery", message: $0, details: nil) } ?? answer)
    }
  }
}

/// CryptoKit's Ed25519, which Kotlin can't reach.
private final class Ed25519: LiveryEmbedVerifier {
  func verify(publicKey: Data, message: Data, signature: Data) -> Bool {
    (try? Curve25519.Signing.PublicKey(rawRepresentation: publicKey))?.isValidSignature(signature, for: message) ?? false
  }
}

private final class CardFactory: NSObject, FlutterPlatformViewFactory {
  private let messenger: FlutterBinaryMessenger

  init(messenger: FlutterBinaryMessenger) { self.messenger = messenger }

  func create(withFrame frame: CGRect, viewIdentifier id: Int64, arguments: Any?) -> FlutterPlatformView {
    CardView(frame: frame, channel: FlutterMethodChannel(name: "\(channelName)/card/\(id)", binaryMessenger: messenger))
  }
}

private final class CardView: NSObject, FlutterPlatformView {
  private let host: CardHostView
  private let channel: FlutterMethodChannel

  init(frame: CGRect, channel: FlutterMethodChannel) {
    self.channel = channel
    host = CardHostView(frame: frame) { message in channel.invokeMethod("message", arguments: message) }
    super.init()
    channel.setMethodCallHandler { [host] call, result in
      guard call.method == "update", let arguments = call.arguments as? [Any], arguments.count == 2,
        let session = arguments[0] as? NSNumber, let request = arguments[1] as? String
      else { return result(FlutterMethodNotImplemented) }
      host.card.update(session: session.int32Value, request: request)
      result(nil)
    }
  }

  deinit { channel.setMethodCallHandler(nil) }

  func view() -> UIView { host }
}

/// One card: a Compose view controller kept inside whichever controller shows this view.
private final class CardHostView: UIView {
  let card: LiveryEmbedCardController

  init(frame: CGRect, onMessage: @escaping (String) -> Void) {
    card = LiveryEmbedCardController(onMessage: onMessage)
    super.init(frame: frame)
  }

  @available(*, unavailable) required init?(coder: NSCoder) { fatalError("made in code only") }

  override func didMoveToWindow() {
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
