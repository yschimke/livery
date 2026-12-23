# The A2UI chat in SwiftUI

The [same messages and signed catalog](../README.md) in A2UI's SwiftUI renderer, on iOS 17 or later
and on the Mac through Catalyst. The code to read is
[`SampleApp.swift`](LiveryA2UISample/SampleApp.swift);
[`Agent.swift`](LiveryA2UISample/Agent.swift) stands in for the agent.

## Run it

With Xcode 26, open `LiveryA2UISample.xcodeproj`, pick an iPhone simulator or *My Mac (Mac
Catalyst)* and press Run. Xcode asks once to trust the A2UI package's build plugin, which writes its
schemas.

From a terminal in this folder, in the simulator that is booted:

```sh
xcodebuild -project LiveryA2UISample.xcodeproj -scheme LiveryA2UISample -skipPackagePluginValidation \
  -destination 'generic/platform=iOS Simulator' -derivedDataPath build/ios ARCHS=arm64 build
xcrun simctl install booted build/ios/Build/Products/Debug-iphonesimulator/LiveryA2UISample.app
xcrun simctl launch --console booted ee.schimke.livery.samples.a2ui
```

On the Mac:

```sh
xcodebuild -project LiveryA2UISample.xcodeproj -scheme LiveryA2UISample -skipPackagePluginValidation \
  -destination 'platform=macOS,variant=Mac Catalyst' -derivedDataPath build/mac build
open build/mac/Build/Products/Debug-maccatalyst/LiveryA2UISample.app
```

## In your own app

`LiveryA2UI` is its own package, in [`swift/LiveryA2UI`](../../../swift/LiveryA2UI), because A2UI's
renderer needs a newer iOS than Livery does. SwiftPM can't depend on a package inside another
repository's folder, so add it by path from a checkout.

- Draw the surface with `LiverySurface`, not A2UI's `Surface`: a Livery component needs the surface
  to send its events.
- Use Catalyst on the Mac. Livery's native player needs UIKit, so an AppKit app has to give
  `LiveryA2UIHost` a `player` of its own.

## Known problems

Both are in rc-swift 4.21.1, the player:

- The speaker card shows `Image 46 declares 1x1 but decodes as 400x400` in place of the card. An
  image drawn by URL has to have the size of its template's placeholder.
- Tapping the star or a speaker's name also sends the card's `openSession`.
