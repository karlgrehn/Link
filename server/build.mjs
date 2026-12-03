import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { build, transform } from 'esbuild';
import { execSync } from 'node:child_process';

const core = readFileSync('src/core.mjs', 'utf8').replace(/^export /gm, '');
const qr = (await transform(readFileSync('node_modules/qrcode-generator/dist/qrcode.js', 'utf8'), { minify: true })).code;
const html = readFileSync('src/web.html', 'utf8').replace('/*CORE*/', () => core).replace('/*QR*/', () => qr);
writeFileSync('src/html.gen.mjs', 'export default ' + JSON.stringify(html) + ';\n');

mkdirSync('dist', { recursive: true });
await build({
  entryPoints: ['src/index.mjs'],
  bundle: true,
  platform: 'node',
  format: 'esm',
  target: 'node24',
  outfile: 'dist/index.mjs',
  minify: true, legalComments: 'none',
});
execSync('cd dist && rm -f ../function.zip && zip -q ../function.zip index.mjs');
console.log('ok');
