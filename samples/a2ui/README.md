# One A2UI chat, on the web, in Compose, SwiftUI, React Native and Flutter

The same agent messages and the same signed catalog, drawn by A2UI's own renderer on each platform.
The cards are [Confetti](https://github.com/joreilly/Confetti)'s conference cards: no sample has any
code for them.

![The web, desktop and Android samples](../../site/assets/a2ui/samples.png)

| Sample | Run it | The code to read |
| --- | --- | --- |
| Web, in Lit | in `web/`: `npm install && npm start`, then open <http://localhost:8080/> | [`app.js`](web/app.js) |
| Desktop | `./gradlew :samples-a2ui-desktop:run` | [`ConferenceAgentApp.kt`](compose/shared/kotlin/ee/schimke/livery/samples/a2ui/ConferenceAgentApp.kt) |
| Android 13 or later | `./gradlew :samples-a2ui-android:installDebug` | the same file |
| iOS 17 or later, and Mac Catalyst | open `swift/LiveryA2UISample.xcodeproj` in Xcode and press Run ([more](swift/README.md)) | [`SampleApp.swift`](swift/LiveryA2UISample/SampleApp.swift) |
| React Native, Android 8 and iOS 15 | see [below](#react-native-and-flutter) | [`App.tsx`](react-native/App.tsx) |
| Flutter, Android 8 and iOS 15 | see [below](#react-native-and-flutter) | [`main.dart`](flutter/lib/main.dart) |

The first start needs a network, to download the catalog.

## What to try

- Tap a star. The agent receives `toggleBookmark` with the bookmark's data path and answers with one
  `updateDataModel` message. The card on screen takes the new value without being drawn again.
- Tap a card, a speaker's name or the speaker card. The agent receives `openSession` or `openSpeaker`.

There is no model here. The agent is a script: [`messages.json`](messages.json) is what it sends, and
a few lines in each app answer the bookmark. The people and talks are invented.

## React Native and Flutter

Both draw with `livery-embed`, this checkout's Kotlin. Build it once, and again when it changes.

For Android, put it in `~/.m2` and say so to the app's build:

```sh
./gradlew publishToMavenLocal
export LIVERY_LOCAL=1 ORG_GRADLE_PROJECT_liveryVersion=0.1.0-SNAPSHOT
```

For iOS, on a Mac:

```sh
./gradlew --max-workers=1 -Dorg.gradle.jvmargs=-Xmx4g :livery-embed:assembleLiveryEmbedReleaseXCFramework
export LIVERY_EMBED_XCFRAMEWORK=$PWD/livery-embed/build/XCFrameworks/release/LiveryEmbed.xcframework
```

Then, in `react-native/`:

```sh
(cd ../../../packages/react-native && npm ci && npm run build)
npm install
npx expo run:android   # or run:ios
```

or in `flutter/`, with Flutter 3.47 or later:

```sh
flutter run
```

## Notes

- The web sample needs `@yschimke/livery-a2ui` 0.43.0 or later.
- The Compose samples use `livery-a2ui-compose`, a prototype that isn't published, so they run only
  in this checkout. A2UI's desktop port and its AndroidX library are different releases;
  `A2uiLibrary.kt` in each app holds what differs.
- Compose gives each card the height its template was authored at, so a short card has space under it.
  The web measures the card.
