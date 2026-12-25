// Makes vendor/remote-compose-player.mjs from the TypeScript player rc-players publishes to Maven
// (`./gradlew :livery-web-core:playerDist`, which webDist runs): a browser script that sets a global
// `RC`, here an ES module exporting the parts src/player.ts imports, minified.
import { transformSync } from 'esbuild';
import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

const from = fileURLToPath(new URL('../../../livery-web-core/build/player-dist/', import.meta.url));
const to = fileURLToPath(new URL('../vendor/remote-compose-player.mjs', import.meta.url));
if (!existsSync(from + 'bundle.js')) throw new Error('Run ./gradlew :livery-web-core:webDist first');
const source = readFileSync(from + 'source.txt', 'utf8').trim();
const { code } = transformSync(
  readFileSync(from + 'bundle.js', 'utf8') + '\nexport const { createPlayer, createHostApi, prepareDocument } = RC;\n',
  { format: 'esm', target: 'es2022', minify: true, legalComments: 'inline' },
);
writeFileSync(to, `/*! ${source}, Apache-2.0: https://github.com/yschimke/rc-players */\n${code}`);
