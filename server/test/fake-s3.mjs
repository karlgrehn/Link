// Speicher-Attrappe für Tests: nimmt nur an, was zur signierten Größe passt.
import http from 'node:http';
export async function fakeS3() {
  const objects = new Map();
  const srv = http.createServer(async (req, res) => {
    const cors = { 'Access-Control-Allow-Origin': '*', 'Access-Control-Allow-Methods': 'GET, PUT, DELETE', 'Access-Control-Allow-Headers': '*' };
    const key = decodeURIComponent(new URL(req.url, 'http://x').pathname);
    const chunks = []; for await (const c of req) chunks.push(c);
    const send = (s, b) => { res.writeHead(s, cors); res.end(b); };
    if (req.method === 'OPTIONS') return send(204);
    if (!/X-Amz-Signature=[0-9a-f]{64}/.test(req.url)) return send(403);
    if (req.method === 'PUT') { objects.set(key, Buffer.concat(chunks)); return send(200); }
    if (req.method === 'DELETE') { objects.delete(key); return send(204); }
    return objects.has(key) ? send(200, objects.get(key)) : send(404);
  });
  await new Promise((r) => srv.listen(0, r));
  return { url: 'http://127.0.0.1:' + srv.address().port, objects, close: () => srv.close() };
}
