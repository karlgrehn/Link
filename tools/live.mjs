// Kleines Werkzeug gegen den echten Server, mit dem Code der Webseite.
//   node tools/live.mjs send "Text"       -> Merksatz (mit einer Testdatei von 1,5 MB)
//   node tools/live.mjs open "satz ..."   -> Inhalt
import '../server/test/xhr.mjs';
import '../web/link/words.js';
import '../web/link/core.js';
const [, , cmd, arg] = process.argv, L = globalThis.Linked;
const body = new Uint8Array(1500000).map((_, i) => i * 31);
if (cmd === 'send') console.log((await L.send({ text: arg, files: [new File([body], 'Test-Datei.bin')], origin: 'https://vici-studios.vercel.app' })).phrase);
else {
  const d = await L.open(await L.redeem(L.readPhrase(arg).phrase));
  const f = []; for (const x of d.files) f.push(`${x.name}:${(await L.download(x)).size}`);
  console.log(JSON.stringify({ text: d.text, files: f }));
}
