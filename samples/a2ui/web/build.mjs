// Bundles the page into build/site, and serves it with --serve.
import { build, context } from 'esbuild';
import { cpSync, rmSync } from 'node:fs';

const site = 'build/site';
const livery = 'node_modules/@yschimke/livery-a2ui/dist';
rmSync(site, { recursive: true, force: true });
cpSync('index.html', `${site}/index.html`);
cpSync('../messages.json', `${site}/messages.json`);
// Livery's Wasm module is loaded from beside the bundle, not bundled into it. It imports js-joda,
// which index.html's import map points at js-joda.mjs.
cpSync(`${livery}/livery-web`, `${site}/livery-web`, { recursive: true });
await build({ stdin: { contents: "export * from '@js-joda/core'", resolveDir: '.' }, bundle: true, format: 'esm', outfile: `${site}/js-joda.mjs` });

const app = { entryPoints: ['app.js'], bundle: true, format: 'esm', target: 'es2022', outfile: `${site}/app.js`, external: ['./livery-web/*'], logLevel: 'warning' };
if (process.argv.includes('--serve')) {
  const watching = await context(app);
  await watching.watch();
  await watching.serve({ servedir: site, port: 8080 });
  console.log('http://localhost:8080/');
} else {
  await build(app);
}
