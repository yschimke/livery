# Vendored: the TypeScript Remote Compose player

`remote-compose-player.mjs` is the TypeScript Remote Compose player, an ES module built with
esbuild (`--bundle --format=esm --platform=browser --target=es2022 --minify --external:canvas`)
from `src/web/main.ts`. It draws a document on a `<canvas>` in the page, and its host API
(`createHostApi`) sets named values on the document while it plays and reports its host actions.

- Source: [yschimke/rc-players](https://github.com/yschimke/rc-players) `third_party/remote-compose-player`,
  `agent/update-vendored-ts-player` at commit `63f4f75` ([#1045](https://github.com/yschimke/rc-players/pull/1045)),
  which includes [yschimke/rc-players#836](https://github.com/yschimke/rc-players/pull/836)
  (retain font height for empty text) and upstream `camaelon/remotecompose-experiments`
  `888e4f9106` (model-space WebGL2 3D backend and `WebGL3DRenderer.destroy()` WebGL context leak
  fix), on top of [yschimke/rc-players#835](https://github.com/yschimke/rc-players/pull/835)
  (root layout measured size) and [yschimke/rc-players#829](https://github.com/yschimke/rc-players/pull/829)
  (NaN-boxed `spacedBy` and rounded-clip radii, click definitions at load).
- License: Apache-2.0.

It isn't published to npm. When it is, this package depends on it instead.
`remote-compose-player.d.mts` declares only the parts `@yschimke/livery-a2ui` uses.
