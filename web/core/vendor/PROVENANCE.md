# The TypeScript Remote Compose player

`remote-compose-player.mjs` is the TypeScript Remote Compose player. It draws a document on a
`<canvas>` in the page, and its host API (`createHostApi`) sets named values on the document while
it plays and reports its host actions. It isn't checked in: the build makes it.

- Source: the browser bundle
  [yschimke/rc-players](https://github.com/yschimke/rc-players) publishes to Maven Central,
  `ee.schimke.composeai:remote-compose-player-js-dist`, at the version pinned by the `rc-players`
  BOM in `gradle/libs.versions.toml`. The module's first line names the version it was made from.
- Build: `./gradlew :livery-web-core:webDist` fetches it, and `npm run build` in `web/core`
  (`scripts/copy-player.mjs`) turns the browser script into a minified ES module exporting
  `createPlayer` and `createHostApi`.
- Upstream: rc-players' `third_party/remote-compose-player/PROVENANCE.md` records the
  `camaelon/remotecompose-experiments` commit and the local changes.
- License: Apache-2.0.

It isn't published to npm. When it is, this package depends on it instead.
`remote-compose-player.d.mts` is checked in, and declares only the parts `@yschimke/livery-a2ui`
uses. A part it adds is also added to the export in `scripts/copy-player.mjs`.
