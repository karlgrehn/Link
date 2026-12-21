// Node kennt kein XMLHttpRequest. Gerade genug davon für core.js.
globalThis.XMLHttpRequest ??= class {
  upload = {};
  open(m, u) { this.m = m; this.u = u; }
  async send(body) {
    try { const r = await fetch(this.u, { method: this.m, body: Buffer.from(await body.arrayBuffer()) }); this.status = r.status; this.onload(); } catch { this.onerror(); }
  }
};
