// Teilen core: Schlüssel, Ableitung, Ver-/Entschlüsselung, Stream-Leser.
// Läuft identisch im Browser (WebCrypto) und in Node 20+ (Tests).
const ALPHA = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
const te = new TextEncoder();
const td = new TextDecoder();
const subtle = globalThis.crypto.subtle;

export const b64u = {
  enc(bytes) {
    let s = '';
    for (const b of bytes) s += String.fromCharCode(b);
    return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  },
  dec(str) {
    let s = str.replace(/-/g, '+').replace(/_/g, '/');
    while (s.length % 4) s += '=';
    const raw = atob(s);
    const out = new Uint8Array(raw.length);
    for (let i = 0; i < raw.length; i++) out[i] = raw.charCodeAt(i);
    return out;
  },
};

function toBase32(bytes) {
  let bits = 0, val = 0, out = '';
  for (const b of bytes) {
    val = (val << 8) | b;
    bits += 8;
    while (bits >= 5) {
      out += ALPHA[(val >>> (bits - 5)) & 31];
      bits -= 5;
    }
    val &= (1 << bits) - 1;
  }
  if (bits > 0) out += ALPHA[(val << (5 - bits)) & 31];
  return out;
}

function fromBase32(str) {
  let bits = 0, val = 0;
  const out = [];
  for (const ch of str) {
    const v = ALPHA.indexOf(ch);
    if (v < 0) return null;
    val = (val << 5) | v;
    bits += 5;
    if (bits >= 8) {
      out.push((val >>> (bits - 8)) & 255);
      bits -= 8;
    }
    val &= (1 << bits) - 1;
  }
  return new Uint8Array(out);
}

async function checkChars(bytes) {
  const h = new Uint8Array(await subtle.digest('SHA-256', bytes));
  return ALPHA[h[0] >>> 3] + ALPHA[((h[0] & 7) << 2) | (h[1] >>> 6)];
}

function group(s) {
  return s.match(/.{1,4}/g).join('-');
}

// 128 Bit Zufall + 2 Prüfzeichen = 28 Zeichen, in 7 Vierergruppen.
export async function generateKey() {
  const bytes = globalThis.crypto.getRandomValues(new Uint8Array(16));
  return { bytes, text: group(toBase32(bytes) + (await checkChars(bytes))) };
}

// Gibt die 16 Schlüssel-Bytes zurück oder null bei Tippfehler.
export async function parseKey(input) {
  const clean = String(input).toUpperCase().replace(/[^A-Z0-9]/g, '');
  if (clean.length !== 28) return null;
  const bytes = fromBase32(clean.slice(0, 26));
  if (!bytes) return null;
  const key = bytes.slice(0, 16);
  if (toBase32(key) !== clean.slice(0, 26)) return null;
  if ((await checkChars(key)) !== clean.slice(26)) return null;
  return key;
}

export async function keyText(bytes) {
  return group(toBase32(bytes) + (await checkChars(bytes)));
}

// Aus dem Schlüssel werden Zugangstoken (geht an den Server) und
// AES-Schlüssel (bleibt auf dem Gerät) getrennt abgeleitet.
export async function deriveKeys(keyBytes) {
  const ikm = await subtle.importKey('raw', keyBytes, 'HKDF', false, ['deriveBits', 'deriveKey']);
  const salt = te.encode('teilen-v1');
  const authBits = await subtle.deriveBits(
    { name: 'HKDF', hash: 'SHA-256', salt, info: te.encode('auth') }, ikm, 256);
  const aes = await subtle.deriveKey(
    { name: 'HKDF', hash: 'SHA-256', salt, info: te.encode('enc') },
    ikm, { name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt']);
  return { token: b64u.enc(new Uint8Array(authBits)), aes };
}

export async function encrypt(aes, obj) {
  const iv = globalThis.crypto.getRandomValues(new Uint8Array(12));
  const ct = new Uint8Array(await subtle.encrypt({ name: 'AES-GCM', iv }, aes, te.encode(JSON.stringify(obj))));
  const out = new Uint8Array(12 + ct.length);
  out.set(iv, 0);
  out.set(ct, 12);
  return b64u.enc(out);
}

export async function decrypt(aes, blob) {
  const raw = b64u.dec(blob);
  if (raw.length < 12 + 16) throw new Error('zu kurz');
  const pt = await subtle.decrypt({ name: 'AES-GCM', iv: raw.slice(0, 12) }, aes, raw.slice(12));
  return JSON.parse(td.decode(pt));
}

export function randomId() {
  return Array.from(globalThis.crypto.getRandomValues(new Uint8Array(8)), (b) => b.toString(16).padStart(2, '0')).join('');
}

export async function sendBlob(base, token, sender, blob) {
  const res = await fetch(`${base}/v1/send`, {
    method: 'POST',
    headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' },
    body: JSON.stringify({ s: sender, b: blob }),
  });
  if (!res.ok) throw new Error('HTTP ' + res.status);
  return (await res.json()).id;
}

// Liest den SSE-Strom. onEvent({event, id, data}). Endet bei Abbruch oder Verbindungsende.
export async function readEvents(base, token, since, onEvent, signal, onBytes) {
  const res = await fetch(`${base}/v1/stream?since=${since}`, {
    headers: { Authorization: 'Bearer ' + token },
    signal,
  });
  if (!res.ok) throw new Error('HTTP ' + res.status);
  const reader = res.body.getReader();
  const dec = new TextDecoder();
  let buf = '';
  for (;;) {
    const { value, done } = await reader.read();
    if (done) return;
    if (onBytes) onBytes();
    buf += dec.decode(value, { stream: true });
    let i;
    while ((i = buf.indexOf('\n\n')) >= 0) {
      const block = buf.slice(0, i);
      buf = buf.slice(i + 2);
      let event = 'message', data = null, id = null;
      for (const line of block.split('\n')) {
        if (line.startsWith('event:')) event = line.slice(6).trim();
        else if (line.startsWith('data:')) data = line.slice(5).trim();
        else if (line.startsWith('id:')) id = line.slice(3).trim();
      }
      if (data !== null) onEvent({ event, id, data: JSON.parse(data) });
    }
  }
}
