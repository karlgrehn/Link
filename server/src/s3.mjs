// Kleiner S3-Client für den Neon-Speicher: vorsignierte Adressen (SigV4, Pfad-Stil), ohne Abhängigkeiten.
import { createHash, createHmac } from 'node:crypto';

const hmac = (k, s) => createHmac('sha256', k).update(s).digest();
const e = (s) => encodeURIComponent(s).replace(/[!'()*]/g, (c) => '%' + c.charCodeAt(0).toString(16).toUpperCase());

export function createStore({ endpoint, region, accessKeyId, secretAccessKey, bucket }) {
  const base = new URL(endpoint);
  // headers werden mitsigniert: Beim Hochladen legt content-length die Größe verbindlich fest.
  function presign(method, key, expires, headers = {}) {
    const date = new Date().toISOString().replace(/[-:]|\.\d{3}/g, '');
    const scope = `${date.slice(0, 8)}/${region}/s3/aws4_request`;
    const h = { host: base.host, ...headers };
    const names = Object.keys(h).sort();
    const path = '/' + [bucket, ...key.split('/')].map(e).join('/');
    const q = Object.entries({
      'X-Amz-Algorithm': 'AWS4-HMAC-SHA256',
      'X-Amz-Credential': `${accessKeyId}/${scope}`,
      'X-Amz-Date': date,
      'X-Amz-Expires': String(expires),
      'X-Amz-SignedHeaders': names.join(';'),
    }).map(([k, v]) => `${e(k)}=${e(v)}`).sort().join('&');
    const canon = [method, path, q, ...names.map((n) => `${n}:${h[n]}`), '', names.join(';'), 'UNSIGNED-PAYLOAD'].join('\n');
    const toSign = ['AWS4-HMAC-SHA256', date, scope, createHash('sha256').update(canon).digest('hex')].join('\n');
    const key4 = ['s3', 'aws4_request'].reduce(hmac, hmac(hmac('AWS4' + secretAccessKey, date.slice(0, 8)), region));
    return `${base.origin}${path}?${q}&X-Amz-Signature=${createHmac('sha256', key4).update(toSign).digest('hex')}`;
  }
  return {
    putUrl: (key, size) => presign('PUT', key, 3600, { 'content-length': String(size) }),
    getUrl: (key) => presign('GET', key, 3600),
    async remove(key) {
      const r = await fetch(presign('DELETE', key, 300), { method: 'DELETE' });
      if (!r.ok && r.status !== 404) throw new Error('s3 ' + r.status);
    },
  };
}
