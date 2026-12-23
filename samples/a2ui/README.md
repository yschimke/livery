# One A2UI chat, on the web, in Compose and in SwiftUI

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

The first start needs a network, to download the catalog.

## What to try

- Tap a star. The agent receives `toggleBookmark` with the bookmark's data path and answers with one
  `updateDataModel` message. The card on screen takes the new value without being drawn again.
- Tap a card, a speaker's name or the speaker card. The agent receives `openSession` or `openSpeaker`.

There is no model here. The agent is a script: [`messages.json`](messages.json) is what it sends, and
a few lines in each app answer the bookmark. The people and talks are invented.

## Notes

- The web sample needs a `@yschimke/livery-a2ui` newer than 0.42.0, which sends an event's data paths
  unresolved and crops JPEG photos. Until one is released, build the package from this checkout (its
  [README](../../web/a2ui/README.md#develop) says how), run `npm pack` in `web/a2ui`, and after
  `npm install` here run `npm install --no-save` with the `.tgz` it wrote.
- The Compose samples use `livery-a2ui-compose`, a prototype that isn't published, so they run only
  in this checkout. A2UI's desktop port and its AndroidX library are different releases;
  `A2uiLibrary.kt` in each app holds what differs.
- The SwiftUI sample can't draw the speaker card yet, and a tap on a star or a speaker's name also
  opens the session: both wait for fixes in the player ([details](swift/README.md#known-problems)).
- Compose gives each card the height its template was authored at, so a short card has space under it.
  The web measures the card.
