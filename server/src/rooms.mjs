// Gemeinsame Sitzungen: alle mit demselben Schlüssel sehen und ändern denselben verschlüsselten Stand, live per SSE.
// Der Server kennt weder Inhalt noch Dateinamen noch Merksatz.
import { createHash } from 'node:crypto';

const ID_RE = /^[A-Za-z0-9_-]{16}$/;
const FID_RE = /^[A-Za-z0-9_-]{12}$/;
const KEY_RE = /^[A-Za-z0-9_-]{43}$/;
const BLOB_RE = /^[A-Za-z0-9_-]+$/;
const MAX_STATE = 200_000;
const MAX_FILES = 20;
const MAX_PHRASES = 6;
const MAX_CLIENTS_PER_ROOM = 20;
const UNUSED_HOURS = 12;                 // nie etwas hineingelegt
export const ROOM_DAYS = 7;              // ab dem letzten Gebrauch
const ACTIVE_MS = 3 * 60_000;            // so lange nach der letzten Änderung wird die Datenbank eng abgefragt
const TOUCH_MS = 3_600_000;
const sha = (s) => createHash('sha256').update(s).digest('hex');
const DEAD = `(touched_at < now() - interval '${ROOM_DAYS} days' or (rev = 1 and touched_at < now() - interval '${UNUSED_HOURS} hours'))`;

export function createRooms({ db, store, reply, cors, hit, hitIp, ipsOf, reserve, admit, maxBytes, activePollMs = 3000, idlePollMs, pingMs = 20_000 }) {
  const rooms = new Map(); // id -> { clients:Set, rev, active }
  const enc = new TextEncoder();
  let timer = null, ping = null, lastPoll = 0, polling = false;

  const validPhrase = (l, w) => typeof l === 'string' && KEY_RE.test(l) && typeof w === 'string' && w.length >= 20 && w.length <= 200 && BLOB_RE.test(w);
  const validState = (b) => typeof b === 'string' && b.length >= 20 && b.length <= MAX_STATE && BLOB_RE.test(b);
  const body = async (req) => { try { return (await req.json()) || {}; } catch { return {}; } };

  function push(room, c, chunk) {
    try { c.controller.enqueue(enc.encode(chunk)); } catch { leave(room, c); }
  }
  const event = (name, data) => `event: ${name}\ndata: ${JSON.stringify(data)}\n\n`;
  function tell(room, name, data) { for (const c of [...room.clients]) push(room, c, event(name, data)); }
  function leave(room, c) {
    if (!room.clients.delete(c)) return;
    if (room.clients.size) tell(room, 'here', { n: room.clients.size });
    else if (rooms.get(room.id) === room) rooms.delete(room.id);
    if (!rooms.size) { clearInterval(timer); clearInterval(ping); timer = ping = null; }
  }
  function changed(id, rev, b) {
    const room = rooms.get(id);
    if (!room || rev <= room.rev) return;
    room.rev = rev; room.active = Date.now();
    tell(room, 'state', { rev, b });
  }
  function gone(id) {
    const room = rooms.get(id);
    if (!room) return;
    tell(room, 'gone', {});
    for (const c of [...room.clients]) { room.clients.delete(c); try { c.controller.close(); } catch {} }
    rooms.delete(id);
  }

  // Läuft der Server in mehreren Instanzen, erfährt eine von Änderungen der anderen nur über die Datenbank.
  // Eng nur, solange in einer Sitzung etwas passiert. Sonst selten, damit die Datenbank einschlafen kann.
  async function poll() {
    const now = Date.now();
    const list = [...rooms.values()].filter((r) => now - r.active < ACTIVE_MS || now - lastPoll > idlePollMs);
    if (polling || !list.length) return;
    polling = true; lastPoll = now;
    try {
      const { rows } = await db.query('select id, rev from rooms where id = any($1::text[])', [list.map((r) => r.id)]);
      const revs = new Map(rows.map((r) => [r.id, Number(r.rev)]));
      for (const r of list) {
        if (!revs.has(r.id)) { gone(r.id); continue; }
        if (revs.get(r.id) <= r.rev) continue;
        const x = (await db.query('select blob, rev from rooms where id = $1', [r.id])).rows[0];
        if (x) changed(r.id, Number(x.rev), x.blob);
      }
    } catch (e) { console.error('[rooms]', e && e.message); } finally { polling = false; }
  }

  async function removeRoom(id) {
    const { rows } = await db.query('select fid from room_files where room_id = $1', [id]);
    for (const r of rows) if (store) await store.remove(`r/${id}/${r.fid}`);
    await db.query('delete from rooms where id = $1', [id]);
    gone(id);
  }
  async function sweep() {
    const { rows } = await db.query(`select id from rooms where ${DEAD} order by touched_at limit 200`);
    for (const r of rows) { try { await removeRoom(r.id); } catch (e) { console.error('[rooms sweep]', e && e.message); } }
    return rows.length;
  }

  async function addPhrase(id, l, w) {
    const r = await db.query(
      `insert into room_phrases (lookup, room_id, wrapped) select $1, $2, $3
       where (select count(*) from room_phrases where room_id = $2) < ${MAX_PHRASES}
         and not exists (select 1 from phrases where lookup = $1) on conflict (lookup) do nothing returning lookup`, [l, id, w]);
    return r.rows.length > 0;
  }

  async function create(req, ip) {
    if (!hitIp('rn', ip, 30)) return reply({ error: 'rate' }, 429);
    const { id, t, b, l, w } = await body(req);
    if (typeof id !== 'string' || !ID_RE.test(id) || typeof t !== 'string' || !KEY_RE.test(t) || !validState(b) || !validPhrase(l, w)) return reply({ error: 'body' }, 400);
    const r = await db.query('insert into rooms (id, tok, blob) values ($1, $2, $3) on conflict (id) do nothing returning rev', [id, sha(t), b]);
    if (!r.rows.length) return reply({ error: 'exists' }, 409);
    if (!(await addPhrase(id, l, w))) { await db.query('delete from rooms where id = $1', [id]); return reply({ error: 'taken' }, 409); }
    sweep().catch((e) => console.error('[rooms sweep]', e && e.message));
    return reply({ rev: 1 });
  }

  // Liefert die Sitzung, wenn der Zugang stimmt. Falscher Zugang sieht aus wie „gibt es nicht“.
  async function find(id, req) {
    const m = /^Bearer ([A-Za-z0-9_-]{43})$/.exec(req.headers.get('authorization') || '');
    if (!m) return null;
    const r = await db.query(`select rev, blob, touched_at < now() - interval '${TOUCH_MS / 1000} seconds' as old from rooms where id = $1 and tok = $2 and not ${DEAD}`, [id, sha(m[1])]);
    const x = r.rows[0];
    if (x && x.old) await db.query('update rooms set touched_at = now() where id = $1', [id]);
    return x ? { rev: Number(x.rev), b: x.blob } : null;
  }

  async function save(req, id) {
    if (!hit('rw:' + id, 600)) return reply({ error: 'rate' }, 429);
    const { rev, b } = await body(req);
    if (!Number.isSafeInteger(rev) || !validState(b)) return reply({ error: 'body' }, 400);
    const r = await db.query('update rooms set blob = $3, rev = rev + 1, touched_at = now() where id = $1 and rev = $2 returning rev', [id, rev, b]);
    if (!r.rows.length) {
      // Jemand war schneller: aktuellen Stand mitgeben, das Gerät führt beides zusammen.
      const x = (await db.query('select rev, blob from rooms where id = $1', [id])).rows[0];
      return x ? reply({ error: 'conflict', rev: Number(x.rev), b: x.blob }, 409) : reply({ error: 'gone' }, 404);
    }
    changed(id, Number(r.rows[0].rev), b);
    return reply({ rev: Number(r.rows[0].rev) });
  }

  async function addFile(req, id, ip) {
    if (!hitIp('rf', ip, 60)) return reply({ error: 'rate' }, 429);
    const { f, n } = await body(req);
    if (typeof f !== 'string' || !FID_RE.test(f) || !Number.isSafeInteger(n) || n < 1) return reply({ error: 'body' }, 400);
    if (!store) return reply({ error: 'no_store' }, 503);
    const s = (await db.query('select count(*)::int as c, coalesce(sum(bytes), 0)::text as t from room_files where room_id = $1', [id])).rows[0];
    if (Number(s.c) >= MAX_FILES) return reply({ error: 'too_many' }, 413);
    if (Number(s.t) + n > maxBytes) return reply({ error: 'too_big' }, 413);
    const no = await reserve(n, ip);
    if (no) return no;
    const r = await db.query('insert into room_files (room_id, fid, bytes) values ($1, $2, $3) on conflict do nothing returning fid', [id, f, n]);
    if (!r.rows.length) return reply({ error: 'taken' }, 409);
    return reply({ put: store.putUrl(`r/${id}/${f}`, n) });
  }

  function stream(req, id, now, ip) {
    let room = rooms.get(id);
    if (room && room.clients.size >= MAX_CLIENTS_PER_ROOM) return reply({ error: 'too_many_devices' }, 429);
    if (!admit(ip)) return reply({ error: 'busy' }, 503);
    let client;
    const s = new ReadableStream({
      start(controller) {
        room = rooms.get(id);
        if (!room) rooms.set(id, (room = { id, clients: new Set(), rev: now.rev, active: 0 }));
        room.active = Date.now();
        client = { controller, ip };
        // Zwischen Lesen und Anmelden kann sich der Stand geändert haben. Dann holt ihn der nächste Abgleich.
        room.rev = Math.min(room.rev, now.rev);
        room.clients.add(client);
        push(room, client, event('state', { rev: now.rev, b: now.b }));
        tell(room, 'here', { n: room.clients.size });
        timer ??= setInterval(poll, activePollMs); timer.unref?.();
        ping ??= setInterval(() => { for (const r of rooms.values()) for (const c of [...r.clients]) push(r, c, ': ping\n\n'); }, pingMs); ping.unref?.();
      },
      cancel() { leave(room, client); },
    });
    req.signal?.addEventListener('abort', () => leave(room, client));
    return new Response(s, { headers: { ...cors, 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-cache, no-transform', 'X-Accel-Buffering': 'no' } });
  }

  return {
    sweep,
    clients: () => [...rooms.values()].flatMap((r) => [...r.clients]),
    async bytes() { return Number((await db.query('select coalesce(sum(bytes), 0)::text as t from room_files')).rows[0].t); },
    async phrase(l) {
      const r = await db.query(`select p.wrapped from room_phrases p join rooms on rooms.id = p.room_id where p.lookup = $1 and not ${DEAD}`, [l]);
      return r.rows[0] ? { room: 1, w: r.rows[0].wrapped } : null;
    },
    async fetch(req, url) {
      if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: cors });
      const ip = ipsOf(req);
      const [, , , id, what, fid] = url.pathname.split('/');
      if (!id) return req.method === 'POST' ? create(req, ip) : reply({ error: 'method' }, 405);
      if (!ID_RE.test(id)) return reply({ error: 'id' }, 400);
      if (!hitIp('r', ip, 900)) return reply({ error: 'rate' }, 429);
      const now = await find(id, req);
      if (!now) return reply({ error: 'gone' }, 404);
      const on = `${req.method} ${what || ''}`;
      if (on === 'GET ') return reply(now);
      if (on === 'PUT ') return save(req, id);
      if (on === 'DELETE ') { await removeRoom(id); return reply({ ok: true }); }
      if (on === 'GET stream') return stream(req, id, now, ip);
      if (on === 'POST file') return addFile(req, id, ip);
      if (on === 'POST phrase') {
        const { l, w } = await body(req);
        if (!validPhrase(l, w)) return reply({ error: 'body' }, 400);
        if (!hitIp('rp', ip, 20)) return reply({ error: 'rate' }, 429);
        return (await addPhrase(id, l, w)) ? reply({ ok: true }) : reply({ error: 'taken' }, 409);
      }
      if (what === 'file' && FID_RE.test(fid || '')) {
        const r = await db.query('select 1 as x from room_files where room_id = $1 and fid = $2', [id, fid]);
        if (!r.rows.length) return reply({ error: 'gone' }, 404);
        if (req.method === 'GET') return reply({ get: store.getUrl(`r/${id}/${fid}`) });
        if (req.method === 'DELETE') {
          await store.remove(`r/${id}/${fid}`);
          await db.query('delete from room_files where room_id = $1 and fid = $2', [id, fid]);
          return reply({ ok: true });
        }
      }
      return reply({ error: 'method' }, 405);
    },
  };
}
