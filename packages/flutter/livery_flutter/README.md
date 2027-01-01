# Livery for Flutter

[Livery](https://livery.coo.ee/) cards in a Flutter app: server-driven Remote Compose templates,
chosen, verified and filled in on the device.

Choosing, trust, binding and actions are Livery's own Kotlin (`livery-embed`), the same on Android and
iOS. Each card is a platform view drawn by Compose Multiplatform. Nothing of Livery is written again
in Dart. For cards in an A2UI surface, add [`livery_flutter_a2ui`](../livery_flutter_a2ui).

> Prototype: used from a checkout of this repository. It is not on pub.dev yet.

## Set up

**Android**: Android 8 and `compileSdk` 37.1, which Compose 1.13 asks for. In
`android/app/build.gradle.kts`:

```kotlin
android {
  compileSdk { version = release(37) { minorApiLevel = 1 } }
  defaultConfig { minSdk = 26 }
}
```

**iOS**: iOS 15, on a device or an Apple silicon simulator, with CocoaPods. The pod needs
`LiveryEmbed.xcframework`, built from this repository on a Mac:

```sh
./gradlew --max-workers=1 -Dorg.gradle.jvmargs=-Xmx4g :livery-embed:assembleLiveryEmbedReleaseXCFramework
export LIVERY_EMBED_XCFRAMEWORK=$PWD/livery-embed/build/XCFrameworks/release/LiveryEmbed.xcframework
```

Compose has no x86_64 simulator build. Flutter's own settings replace what the pod excludes, so to run
on a simulator add this at the end of `ios/Flutter/Debug.xcconfig` and `ios/Flutter/Release.xcconfig`,
after `#include "Generated.xcconfig"`:

```
EXCLUDED_ARCHS[sdk=iphonesimulator*]=i386 x86_64
```

## Draw a card

Open a catalog once, and share the session between its cards:

```dart
final session = await LiverySession.open(
  const LiveryConfig(
    catalog: 'https://example.com/catalog/',
    keys: [LiveryKey(keyId: 'example', publicKey: '…')],
  ),
);

LiveryCard(
  session: session,
  contract: 'shop/quantity@1',
  data: {'name': 'Oats', 'quantity': quantity},
  onAction: (action) {},
  onChanged: (input, value) => setState(() => quantity = value! as num),
  fallback: (context, reason) => const PlainCard(),
)
```

- The card is as tall as its design asks. Pass `estimatedHeight` to keep room for the first one of a
  kind, or `fillHeight: true` to draw in the height it is given.
- New `data` moves the values of the card on screen, without drawing it again from the start.
- `fallback` shows when nothing can draw: no network yet, or data the contract refuses.
- `session.events` is Livery's events (impressions, actions, errors) for your analytics.
