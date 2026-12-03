import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { build, transform } from 'esbuild';
import { execSync } from 'node:child_process';



const html = '';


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
