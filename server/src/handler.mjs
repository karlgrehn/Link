// Teilen Relay: speichert nur verschlüsselte Blobs pro Kanal und streamt sie per SSE.
// Der Server kennt weder Schlüssel noch Klartext. Kanal = SHA-256(Zugangstoken).
import { createHash, createPublicKey, verify as cverify, randomBytes } from 'node:crypto';
import { createRooms } from './rooms.mjs';

const TOKEN_RE = /^[A-Za-z0-9_-]{43}$/;
const BLOB_RE = /^[A-Za-z0-9_-]+$/;
const MAX_BLOB = 200_000;       // Zeichen (~150 KB verschlüsselt)
const KEEP_PER_CHANNEL = 100;
const MAX_CLIENTS = 500;
const MAX_CLIENTS_PER_CHANNEL = 10;
const SEND_LIMIT_PER_MIN = 60;
const POLL_MS = 15 * 60_000; // Sicherheitsnetz für mehrere Isolates; Normalfall läuft über den Speicher (Neon-Free: Compute soll einschlafen können)
const PING_MS = 20_000;
const KEEP_HOURS = 12;
const AUTH_BASE = 'https://ep-summer-rain-bauv2z21.neonauth.c-8.eu-central-1.aws.neon.tech/neondb/auth';
const JWKS_URL = AUTH_BASE + '/.well-known/jwks.json';
const MAX_DROP = 200_000;
const DROP_LIMIT_PER_MIN = 20;
const MAX_FILES = 20;
export const MAX_DROP_BYTES = 105_000_000;   // je Übertragung, verschlüsselt (100 MB Nutzdaten plus Aufschlag)
const MAX_TOTAL_BYTES = 4_000_000_000;       // Neon-Free hat 5 GB Speicher
const PHRASE_LIMIT_PER_MIN = 20;
const LOOKUP_RE = /^[A-Za-z0-9_-]{43}$/;
const LIVE_LIMIT_PER_MIN = 600;
const MAX_CLIENTS_PER_IP = 30;
const DROP_BYTES_PER_IP = 1_000_000_000;     // reservierter Speicher je Absender und Frist, sonst belegt einer allein alles
const HOP_FACTOR = 10;
const b64uDec = (s) => Buffer.from(s, 'base64url');
let jwks = { keys: [], at: 0 };
async function loadJwks() {
  const r = await fetch(JWKS_URL);
  if (!r.ok) throw new Error('jwks ' + r.status);
  jwks = { keys: (await r.json()).keys || [], at: Date.now() };
}
// Prüft ein Neon-Auth-JWT (EdDSA/RS256/ES256 über JWKS) und gibt die Konto-ID (sub) zurück.
async function jwtSub(req) {
  const m = /^Bearer ([A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+)$/.exec(req.headers.get('authorization') || '');
  if (!m) return null;
  const [h, p, sig] = m[1].split('.');
  let head, pay;
  try { head = JSON.parse(b64uDec(h).toString()); pay = JSON.parse(b64uDec(p).toString()); } catch { return null; }
  if (!pay.sub || (pay.exp && pay.exp * 1000 < Date.now())) return null;
  const find = () => jwks.keys.find((k) => !head.kid || k.kid === head.kid);
  if (Date.now() - jwks.at > 3_600_000 || !find()) await loadJwks();
  const jwk = find();
  if (!jwk) return null;
  const key = createPublicKey({ key: jwk, format: 'jwk' });
  const data = Buffer.from(h + '.' + p);
  const s = b64uDec(sig);
  const ok = head.alg === 'EdDSA' ? cverify(null, data, key, s)
    : head.alg === 'RS256' ? cverify('sha256', data, key, s)
    : head.alg === 'ES256' ? cverify('sha256', data, { key, dsaEncoding: 'ieee-p1363' }, s)
    : false;
  return ok ? String(pay.sub) : null;
}
const CORS = { 'Access-Control-Allow-Origin': '*', 'Access-Control-Allow-Methods': 'GET, POST, PUT, DELETE, OPTIONS', 'Access-Control-Allow-Headers': 'Content-Type, Authorization', 'Access-Control-Max-Age': '86400' };
function jsonCors(obj, status = 200) {
  const r = json(obj, status);
  for (const [k, v] of Object.entries(CORS)) r.headers.set(k, v);
  return r;
}

const enc = new TextEncoder();

function json(obj, status = 200) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' },
  });
}

// x-forwarded-for: Den vorderen Wert kann ein Aufrufer selbst setzen, der hintere stammt vom letzten Proxy,
// kann aber für viele Nutzer gleich sein. Deshalb gilt die enge Grenze vorn und die weite (HOP_FACTOR) hinten.
function ipsOf(req) {
  const l = (req.headers.get('x-forwarded-for') || 'x').split(',').map((x) => x.trim()).filter(Boolean);
  return { first: l[0] || 'x', hop: l[l.length - 1] || 'x' };
}

function channelOf(req) {
  const m = /^Bearer ([A-Za-z0-9_-]+)$/.exec(req.headers.get('authorization') || '');
  if (!m || !TOKEN_RE.test(m[1])) return null;
  return createHash('sha256').update(m[1]).digest('hex');
}

export function createApp(db, { html, pollMs = POLL_MS, roomPollMs, store = null }) {
  const clients = new Set();
  const rate = new Map();
  let pollTimer = null;
  let pingTimer = null;
  let polling = false;
  let swept = 0;
  const rooms = createRooms({ db, store, reply: jsonCors, cors: CORS, hit, hitIp, ipsOf, reserve, admit, maxBytes: MAX_DROP_BYTES, activePollMs: roomPollMs, idlePollMs: pollMs, pingMs: PING_MS });

  function push(c, chunk) {
    try {
      c.controller.enqueue(enc.encode(chunk));
    } catch {
      clients.delete(c);
    }
  }

  function deliver(c, id, sender, blob) {
    if (c.seen.has(id)) return;
    c.seen.add(id);
    if (c.seen.size > 500) { c.seen = new Set([id]); c.floor = Math.max(c.floor, id); }
    push(c, `id: ${id}\ndata: ${JSON.stringify({ id, s: sender, b: blob })}\n\n`);
  }

  // Holt Zeilen aus der Datenbank (Backlog beim Verbinden, seltenes Sicherheitsnetz).
  async function poll(only) {
    const list = only ? [only] : [...clients];
    if (list.length === 0) return;
    if (!only) { if (polling) return; polling = true; }
    try {
      const channels = [...new Set(list.map((c) => c.channel))];
      const min = Math.min(...list.map((c) => c.floor));
      const { rows } = await db.query(
        'select id::text as id, channel, sender, blob from messages where channel = any($1::text[]) and id > $2 order by id limit 500',
        [channels, min],
      );
      for (const r of rows) {
        const id = Number(r.id);
        for (const c of list) if (c.channel === r.channel && id > c.floor) deliver(c, id, r.sender, r.blob);
      }
    } catch (e) {
      console.error('[poll]', e && e.message);
    } finally {
      if (!only) polling = false;
    }
  }

  // Zählt n auf k und meldet, ob die Grenze eingehalten ist. Eine abgelehnte Menge (n > 1) wird nicht mitgezählt.
  function hit(k, max, n = 1, windowMs = 60_000) {
    const now = Date.now();
    let r = rate.get(k);
    if (!r || now >= r.end) { r = { n: 0, end: now + windowMs }; rate.delete(k); rate.set(k, r); }
    if (n > 1 && r.n + n > max) return false;
    r.n += n;
    if (rate.size > 5000 && now - swept > 1000) {
      // Nur Abgelaufenes entfernen. Alles zu leeren würde sämtliche Grenzen auf einmal aufheben.
      swept = now;
      for (const [x, v] of rate) if (now >= v.end) rate.delete(x);
    }
    if (rate.size > 50_000) for (const x of rate.keys()) if (x !== 'p*' && x !== k) { rate.delete(x); break; }
    return r.n <= max;
  }

  function hitIp(kind, ip, max, n = 1, windowMs = 60_000) {
    return hit(kind + ':' + ip.first, max, n, windowMs) && hit(kind + 'h:' + ip.hop, max * HOP_FACTOR, n, windowMs);
  }

  async function handleKey(req) {
    const sub = await jwtSub(req);
    if (!sub) return json({ error: 'auth' }, 401);
    if (!hit('k:' + sub, 30)) return json({ error: 'rate' }, 429);
    const fresh = randomBytes(16).toString('base64url');
    await db.query('insert into accounts (sub, key) values ($1, $2) on conflict (sub) do nothing', [sub, fresh]);
    const r = await db.query('select key from accounts where sub = $1', [sub]);
    return json({ key: r.rows[0].key });
  }

  // Löscht Abgelaufenes: erst die Dateien, dann die Zeile. Klappt eine Datei nicht, bleibt die Zeile für den nächsten Lauf.
  async function sweep() {
    const { rows } = await db.query(
      `select id, cardinality(sizes) as n from drops where created_at < now() - interval '${KEEP_HOURS} hours' order by created_at limit 200`);
    for (const r of rows) {
      try { await removeDrop(r.id, Number(r.n)); } catch (e) { console.error('[sweep]', e && e.message); }
    }
    await db.query(`delete from messages where created_at < now() - interval '${KEEP_HOURS} hours'`);
    return rows.length + await rooms.sweep();
  }

  async function removeDrop(id, n) {
    for (let i = 0; i < n; i++) if (store) await store.remove(`${id}/${i}`);
    await db.query('delete from drops where id = $1', [id]);
  }

  // Prüft, ob noch Platz ist und der Absender ihn nicht allein belegt. Gibt sonst die Absage zurück.
  async function reserve(bytes, ip) {
    const total = async () => Number((await db.query('select coalesce(sum(bytes), 0)::text as t from drops')).rows[0].t) + await rooms.bytes();
    if (await total() + bytes > MAX_TOTAL_BYTES) {
      await sweep();
      if (await total() + bytes > MAX_TOTAL_BYTES) return jsonCors({ error: 'full' }, 507);
    }
    return hitIp('b', ip, DROP_BYTES_PER_IP, bytes, KEEP_HOURS * 3_600_000) ? null : jsonCors({ error: 'rate' }, 429);
  }

  // Offene Live-Verbindungen insgesamt und je Absender begrenzen (Kanäle und Sitzungen zusammen).
  function admit(ip) {
    const all = [...clients, ...rooms.clients()];
    const same = all.filter((c) => c.ip.hop === ip.hop);
    return all.length < MAX_CLIENTS && same.length < MAX_CLIENTS_PER_IP * HOP_FACTOR && same.filter((c) => c.ip.first === ip.first).length < MAX_CLIENTS_PER_IP;
  }

  async function createDrop(req, ip) {
    if (!hitIp('d', ip, DROP_LIMIT_PER_MIN)) return jsonCors({ error: 'rate' }, 429);
    let body;
    try { body = await req.json(); } catch { return jsonCors({ error: 'json' }, 400); }
    const { b, sizes = [], l, w } = body || {};
    if (typeof b !== 'string' || b.length < 20 || b.length > MAX_DROP || !BLOB_RE.test(b)) return jsonCors({ error: 'b' }, 400);
    if (!Array.isArray(sizes) || sizes.length > MAX_FILES || sizes.some((n) => !Number.isSafeInteger(n) || n < 1)) return jsonCors({ error: 'sizes' }, 400);
    if (l !== undefined && (!LOOKUP_RE.test(l) || typeof w !== 'string' || w.length > 200 || w.length < 20 || !BLOB_RE.test(w))) return jsonCors({ error: 'phrase' }, 400);
    const bytes = sizes.reduce((x, n) => x + n, 0);
    if (bytes > MAX_DROP_BYTES) return jsonCors({ error: 'too_big' }, 413);
    if (bytes && !store) return jsonCors({ error: 'no_store' }, 503);
    const no = bytes && await reserve(bytes, ip);
    if (no) return no;
    const id = randomBytes(12).toString('base64url');
    const del = randomBytes(18).toString('base64url');
    await db.query('insert into drops (id, blob, sizes, bytes, del) values ($1, $2, $3::bigint[], $4, $5)',
      [id, b, sizes, bytes, createHash('sha256').update(del).digest('hex')]);
    if (l !== undefined) {
      const r = await db.query('insert into phrases (lookup, drop_id, wrapped) values ($1, $2, $3) on conflict (lookup) do nothing returning lookup', [l, id, w]);
      if (!r.rows.length) { await db.query('delete from drops where id = $1', [id]); return jsonCors({ error: 'taken' }, 409); }
    }
    sweep().catch((e) => console.error('[sweep]', e && e.message));
    return jsonCors({ id, del, put: sizes.map((n, i) => store.putUrl(`${id}/${i}`, n)) });
  }

  async function handleDrop(req, url) {
    if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: CORS });
    const ip = ipsOf(req);
    if (req.method === 'POST') return createDrop(req, ip);
    const id = url.pathname.split('/').pop();
    if (!/^[A-Za-z0-9_-]{16}$/.test(id)) return jsonCors({ error: 'id' }, 400);
    if (!hitIp('g', ip, 120)) return jsonCors({ error: 'rate' }, 429);
    if (req.method === 'DELETE') {
      const m = /^Bearer ([A-Za-z0-9_-]{24})$/.exec(req.headers.get('authorization') || '');
      if (!m) return jsonCors({ error: 'auth' }, 401);
      const r = await db.query('select cardinality(sizes) as n from drops where id = $1 and del = $2', [id, createHash('sha256').update(m[1]).digest('hex')]);
      if (!r.rows.length) return jsonCors({ error: 'gone' }, 404);
      await removeDrop(id, Number(r.rows[0].n));
      return jsonCors({ ok: true });
    }
    if (req.method !== 'GET') return jsonCors({ error: 'method' }, 405);
    const r = await db.query(`select blob, cardinality(sizes) as n, extract(epoch from created_at + interval '${KEEP_HOURS} hours')::bigint as exp from drops where id = $1 and created_at > now() - interval '${KEEP_HOURS} hours'`, [id]);
    if (!r.rows.length) return jsonCors({ error: 'gone' }, 404);
    const n = Number(r.rows[0].n);
    return jsonCors({ b: r.rows[0].blob, exp: Number(r.rows[0].exp), get: Array.from({ length: n }, (_, i) => store.getUrl(`${id}/${i}`)) });
  }

  // Merksatz einlösen. POST, damit der Fingerabdruck in keiner Adresse und keinem Protokoll steht.
  async function handlePhrase(req) {
    if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: CORS });
    if (req.method !== 'POST') return jsonCors({ error: 'method' }, 405);
    const ip = ipsOf(req);
    if (!hitIp('p', ip, PHRASE_LIMIT_PER_MIN) || !hit('p*', 600)) return jsonCors({ error: 'rate' }, 429);
    let body;
    try { body = await req.json(); } catch { return jsonCors({ error: 'json' }, 400); }
    if (!body || !LOOKUP_RE.test(body.l)) return jsonCors({ error: 'l' }, 400);
    const r = await db.query(`select p.drop_id, p.wrapped from phrases p join drops d on d.id = p.drop_id where p.lookup = $1 and d.created_at > now() - interval '${KEEP_HOURS} hours'`, [body.l]);
    if (!r.rows.length) { const x = await rooms.phrase(body.l); return x ? jsonCors(x) : jsonCors({ error: 'gone' }, 404); }
    return jsonCors({ id: r.rows[0].drop_id, w: r.rows[0].wrapped });
  }

  function ensureTimers() {
    if (!pollTimer) {
      pollTimer = setInterval(() => poll(), pollMs);
      pollTimer.unref?.();
    }
    if (!pingTimer) {
      pingTimer = setInterval(() => {
        for (const c of [...clients]) push(c, ': ping\n\n');
      }, PING_MS);
      pingTimer.unref?.();
    }
  }

  function dropTimersIfIdle() {
    if (clients.size === 0) {
      clearInterval(pollTimer);
      clearInterval(pingTimer);
      pollTimer = pingTimer = null;
    }
  }

  async function handleSend(req, channel) {
    let body;
    try { body = await req.json(); } catch { return json({ error: 'json' }, 400); }
    const live = body && body.l === 1;
    if (!hit((live ? 'l:' : '') + channel, live ? LIVE_LIMIT_PER_MIN : SEND_LIMIT_PER_MIN)) return json({ error: 'rate' }, 429);
    const s = body && body.s, b = body && body.b;
    if (typeof s !== 'string' || s.length < 1 || s.length > 64 || !BLOB_RE.test(s)) return json({ error: 's' }, 400);
    if (typeof b !== 'string' || b.length < 20 || b.length > MAX_BLOB || !BLOB_RE.test(b)) return json({ error: 'b' }, 400);

    if (live) {
      // Diktat: nur an gerade verbundene Geräte, nichts wird gespeichert.
      for (const c of [...clients]) if (c.channel === channel) push(c, `event: live\ndata: ${JSON.stringify({ s, b })}\n\n`);
      return json({ ok: true });
    }
    const ins = await db.query(
      'insert into messages (channel, sender, blob) values ($1, $2, $3) returning id::text as id',
      [channel, s, b],
    );
    const id = Number(ins.rows[0].id);
    db.query(
      `delete from messages where channel = $1 and (created_at < now() - interval '12 hours'
        or id <= coalesce((select id from messages where channel = $1 order by id desc offset $2 limit 1), 0))`,
      [channel, KEEP_PER_CHANNEL],
    ).catch((e) => console.error('[cleanup]', e && e.message));
    for (const c of [...clients]) if (c.channel === channel) deliver(c, id, s, b);
    return json({ id });
  }

  async function handleStream(req, channel, url) {
    if ([...clients].filter((c) => c.channel === channel).length >= MAX_CLIENTS_PER_CHANNEL) {
      return json({ error: 'too_many_devices' }, 429);
    }
    const ip = ipsOf(req);
    if (!admit(ip)) return json({ error: 'busy' }, 503);
    const since = url.searchParams.get('since');
    let cursor;
    if (since === null || since === 'latest') {
      const r = await db.query('select coalesce(max(id), 0)::text as m from messages where channel = $1', [channel]);
      cursor = Number(r.rows[0].m);
    } else {
      cursor = Math.max(0, parseInt(since, 10) || 0);
    }
    let client;
    const stream = new ReadableStream({
      start(controller) {
        client = { channel, ip, floor: cursor, seen: new Set(), controller };
        clients.add(client);
        push(client, `retry: 3000\n\nevent: hello\ndata: ${JSON.stringify({ cursor })}\n\n`);
        ensureTimers();
        poll(client);
      },
      cancel() {
        clients.delete(client);
        dropTimersIfIdle();
      },
    });
    req.signal?.addEventListener('abort', () => {
      clients.delete(client);
      dropTimersIfIdle();
    });
    return new Response(stream, {
      headers: {
        'Content-Type': 'text/event-stream',
        'Cache-Control': 'no-cache, no-transform',
        'X-Accel-Buffering': 'no',
      },
    });
  }

  return {
    async fetch(req) {
      const url = new URL(req.url);
      try {
        if (req.method === 'GET' && (url.pathname === '/' || url.pathname === '/index.html')) {
          return new Response(html, {
            headers: {
              'Content-Type': 'text/html; charset=utf-8',
              'Cache-Control': 'no-cache',
              'Referrer-Policy': 'no-referrer',
              'X-Content-Type-Options': 'nosniff',
              'X-Frame-Options': 'DENY',
              'Content-Security-Policy':
                "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline' https://fonts.googleapis.com; font-src https://fonts.gstatic.com; connect-src 'self'; img-src data:; base-uri 'none'; form-action 'none'; frame-ancestors 'none'",
            },
          });
        }
        if (url.pathname === '/v1/health') {
          if (url.searchParams.get('db') === '1') {
            try { await db.query('select 1 as x'); return json({ ok: true, db: true, store: !!store }); } catch (e) { return json({ ok: false, db: false, error: String(e && e.message) }, 500); }
          }
          return json({ ok: true });
        }
        if (url.pathname === '/v1/key' && req.method === 'POST') return await handleKey(req);
        if (url.pathname === '/v1/drop' || url.pathname.startsWith('/v1/drop/')) return await handleDrop(req, url);
        if (url.pathname === '/v1/room' || url.pathname.startsWith('/v1/room/')) return await rooms.fetch(req, url);
        if (url.pathname === '/v1/phrase') return await handlePhrase(req);
        // Zeitplan (alle paar Stunden): löscht nur, was ohnehin abgelaufen ist. Darf deshalb jeder auslösen.
        if (url.pathname === '/v1/sweep' && req.method === 'POST') return hit('sweep', 6) ? json({ ok: true, n: await sweep() }) : json({ error: 'rate' }, 429);
        if (url.pathname === '/v1/send' && req.method === 'POST') {
          const ch = channelOf(req);
          return ch ? await handleSend(req, ch) : json({ error: 'auth' }, 401);
        }
        if (url.pathname === '/v1/messages') {
          if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: CORS });
          if (req.method !== 'DELETE') return jsonCors({ error: 'method' }, 405);
          const ch = channelOf(req);
          if (!ch) return jsonCors({ error: 'auth' }, 401);
          await db.query('delete from messages where channel = $1', [ch]);
          return jsonCors({ ok: true });
        }
        if (url.pathname === '/v1/stream' && req.method === 'GET') {
          const ch = channelOf(req);
          return ch ? await handleStream(req, ch, url) : json({ error: 'auth' }, 401);
        }
        return json({ error: 'not_found' }, 404);
      } catch (e) {
        console.error('[fetch]', e && e.message);
        return json({ error: 'server' }, 500);
      }
    },
  };
}
