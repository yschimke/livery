# Livery for React Native

[Livery](https://livery.coo.ee/) cards in a React Native app: server-driven Remote Compose templates,
chosen, verified and filled in on the device. The same cards can be components of an
[A2UI](https://a2ui.org) surface, in A2UI 0.9 or 1.0.

Choosing, trust, binding and actions are Livery's own Kotlin (`livery-embed`), the same on Android and
iOS. Each card is a native view drawn by Compose Multiplatform. Nothing of Livery is written again in
JavaScript.

> Prototype: used from a checkout of this repository. It is not on npm yet.

## Set up

The app needs React Native 0.84 or later with the New Architecture.

**Android**: Android 8 (`minSdkVersion` 26) and `compileSdk` 37.1, which Compose 1.13 asks for. In an
Expo app the package's config plugin sets both:

```js
// app.config.js
plugins: ['@yschimke/livery-react-native'],
```

Without Expo, in `android/app/build.gradle`:

```groovy
android {
  compileSdk { version = release(37) { minorApiLevel = 1 } }
  defaultConfig { minSdkVersion 26 }
}
```

**iOS**: iOS 15, on a device or an Apple silicon simulator. `pod install` needs
`LiveryEmbed.xcframework`, built from this repository on a Mac:

```sh
./gradlew --max-workers=1 -Dorg.gradle.jvmargs=-Xmx4g :livery-embed:assembleLiveryEmbedReleaseXCFramework
export LIVERY_EMBED_XCFRAMEWORK=$PWD/livery-embed/build/XCFrameworks/release/LiveryEmbed.xcframework
```

## Draw a card

Open a catalog once, and share the session between its cards:

```tsx
import { LiveryCard, LiverySession } from '@yschimke/livery-react-native';

const session = await LiverySession.open({
  catalog: 'https://example.com/catalog/',
  keys: [{ keyId: 'example', publicKey: '…' }],
});

<LiveryCard
  session={session}
  contract="shop/quantity@1"
  data={{ name: 'Oats', quantity }}
  onAction={({ kind, args }) => {}}
  onChange={(input, value) => setQuantity(value)}
  fallback={() => <PlainCard />}
/>
```

- The card is as tall as its design asks. Pass `estimatedHeight` to keep room for the first one of a
  kind, or `style` with a height of your own.
- New `data` moves the values of the card on screen, without drawing it again from the start.
- `fallback` shows when nothing can draw: no network yet, or data the contract refuses.
- `session.onEvent` hears Livery's events (impressions, actions, errors) for your analytics.

## Cards in an A2UI surface

With [`a2ui-react-native-renderer`](https://www.npmjs.com/package/a2ui-react-native-renderer), from
`a2ui/v0_9` or `a2ui/v1`:

```tsx
import { liveryCatalog } from '@yschimke/livery-react-native/a2ui/v1';
import { A2UIRenderer, createA2UIEngine } from 'a2ui-react-native-renderer/v1';

const catalog = await liveryCatalog(session, {
  catalogId: 'https://example.com/a2ui/v1',
  components, // the app's own Column, Text, …: this renderer has none
  onProblem: (component, message) => {}, // tell the agent
});
const engine = createA2UIEngine({ catalogs: [catalog], onAction });

<A2UIRenderer engine={engine} />
```

Each contract the device can draw is a component: `shop/quantity@1` is `ShopQuantity`. Send the agent
`session.catalogSchema(catalogId)` so it knows them. [The guide](../../docs/A2UI.md) says how values,
actions and designs map, and [the sample](../../samples/a2ui) is a whole app.

## Work on it

```sh
npm ci
npm run check && npm test
npm run build
```
