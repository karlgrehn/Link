// Minimaler Postgres-Zugriff über Neons SQL-over-HTTP (keine Abhängigkeiten).
export function createHttpDb(connectionString) {
  const host = new URL(connectionString.replace(/^postgres(ql)?:/, 'http:')).host;
  const url = `https://${host}/sql`;
  const conv = (p) => (Array.isArray(p) ? '{' + p.map((x) => '"' + String(x).replace(/(["\\])/g, '\\$1') + '"').join(',') + '}' : p);
  return {
    async query(text, params = []) {
      const res = await fetch(url, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'Neon-Connection-String': connectionString },
        body: JSON.stringify({ query: text, params: params.map(conv) }),
      });
      const body = await res.json().catch(() => ({}));
      if (!res.ok) throw new Error(`sql ${res.status} ${body.message || ''}`);
      return { rows: body.rows || [] };
    },
  };
}
