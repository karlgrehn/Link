// Teilen Relay: speichert nur verschlüsselte Blobs pro Kanal und streamt sie per SSE.
// Der Server kennt weder Schlüssel noch Klartext. Kanal = SHA-256(Zugangstoken).
import { createHash } from 'node:crypto';

const TOKEN_RE = /^[A-Za-z0-9_-]{43}$/;
const BLOB_RE = /^[A-Za-z0-9_-]+$/;
const MAX_BLOB = 200_000;       // Zeichen (~150 KB verschlüsselt)
const KEEP_PER_CHANNEL = 100;
const MAX_CLIENTS = 500;
const MAX_CLIENTS_PER_CHANNEL = 10;
const SEND_LIMIT_PER_MIN = 60;
const POLL_MS = 15 * 60_000; // Sicherheitsnetz für mehrere Isolates; Normalfall läuft über den Speicher (Neon-Free: Compute soll einschlafen können)
const PING_MS = 20_000;

const enc = new TextEncoder();

function json(obj, status = 200) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' },
  });
}

function channelOf(req) {
  const m = /^Bearer ([A-Za-z0-9_-]+)$/.exec(req.headers.get('authorization') || '');
  if (!m || !TOKEN_RE.test(m[1])) return null;
  return createHash('sha256').update(m[1]).digest('hex');
}

export function createApp(db, { html, pollMs = POLL_MS }) {
  const clients = new Set();
  const rate = new Map();
  let pollTimer = null;
  let pingTimer = null;
  let polling = false;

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
    const now = Date.now();
    const r = rate.get(channel) || { n: 0, t: now };
    if (now - r.t > 60_000) { r.n = 0; r.t = now; }
    if (++r.n > SEND_LIMIT_PER_MIN) return json({ error: 'rate' }, 429);
    rate.set(channel, r);
    if (rate.size > 5000) rate.clear();

    let body;
    try { body = await req.json(); } catch { return json({ error: 'json' }, 400); }
    const s = body && body.s, b = body && body.b;
    if (typeof s !== 'string' || s.length < 1 || s.length > 64 || !BLOB_RE.test(s)) return json({ error: 's' }, 400);
    if (typeof b !== 'string' || b.length < 20 || b.length > MAX_BLOB || !BLOB_RE.test(b)) return json({ error: 'b' }, 400);

    const ins = await db.query(
      'insert into messages (channel, sender, blob) values ($1, $2, $3) returning id::text as id',
      [channel, s, b],
    );
    const id = Number(ins.rows[0].id);
    db.query(
      `delete from messages where channel = $1 and (created_at < now() - interval '24 hours'
        or id <= coalesce((select id from messages where channel = $1 order by id desc offset $2 limit 1), 0))`,
      [channel, KEEP_PER_CHANNEL],
    ).catch((e) => console.error('[cleanup]', e && e.message));
    for (const c of [...clients]) if (c.channel === channel) deliver(c, id, s, b);
    return json({ id });
  }

  async function handleStream(req, channel, url) {
    if (clients.size >= MAX_CLIENTS) return json({ error: 'busy' }, 503);
    if ([...clients].filter((c) => c.channel === channel).length >= MAX_CLIENTS_PER_CHANNEL) {
      return json({ error: 'too_many_devices' }, 429);
    }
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
        client = { channel, floor: cursor, seen: new Set(), controller };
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
            try { await db.query('select 1 as x'); return json({ ok: true, db: true }); } catch (e) { return json({ ok: false, db: false, error: String(e && e.message) }, 500); }
          }
          return json({ ok: true });
        }
        if (url.pathname === '/v1/send' && req.method === 'POST') {
          const ch = channelOf(req);
          return ch ? await handleSend(req, ch) : json({ error: 'auth' }, 401);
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
