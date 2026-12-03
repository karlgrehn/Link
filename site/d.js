(function () {
  'use strict';
  var API = 'https://br-rapid-wildflower-bgysk6mq-teilen.compute.c-9.eu-central-1.aws.neon.tech';
  var $ = function (id) { return document.getElementById(id); };
  function dec(s) {
    s = s.replace(/-/g, '+').replace(/_/g, '/');
    while (s.length % 4) s += '=';
    var r = atob(s), o = new Uint8Array(r.length);
    for (var i = 0; i < r.length; i++) o[i] = r.charCodeAt(i);
    return o;
  }
  function fail(msg) { $('h').textContent = msg; $('info').textContent = 'Bitte lass dir den QR-Code noch einmal zeigen.'; }
  function copy(text, btn) {
    var done = function () { var o = btn.textContent; btn.textContent = 'Kopiert'; setTimeout(function () { btn.textContent = o; }, 1200); };
    if (navigator.clipboard) navigator.clipboard.writeText(text).then(done, function () {});
    else { var t = document.createElement('textarea'); t.value = text; document.body.appendChild(t); t.select(); document.execCommand('copy'); t.remove(); done(); }
  }
  function save(text) {
    var d = new Date(), p = function (n) { return String(n).padStart(2, '0'); };
    var a = document.createElement('a');
    a.href = URL.createObjectURL(new Blob([text], { type: 'text/plain;charset=utf-8' }));
    a.download = 'Link-' + d.getFullYear() + p(d.getMonth() + 1) + p(d.getDate()) + '-' + p(d.getHours()) + p(d.getMinutes()) + '.txt';
    document.body.appendChild(a); a.click(); a.remove();
  }
  var m = /^#([A-Za-z0-9_-]{16})\.([A-Za-z0-9_-]{43})$/.exec(location.hash);
  if (!m) { fail('Dieser Code ist unvollständig.'); return; }
  fetch(API + '/v1/drop/' + m[1]).then(function (r) {
    if (r.status === 404) throw new Error('gone');
    if (!r.ok) throw new Error('net');
    return r.json();
  }).then(function (j) {
    return crypto.subtle.importKey('raw', dec(m[2]), 'AES-GCM', false, ['decrypt']).then(function (k) {
      var raw = dec(j.b);
      return crypto.subtle.decrypt({ name: 'AES-GCM', iv: raw.slice(0, 12) }, k, raw.slice(12)).then(function (pt) {
        var text = JSON.parse(new TextDecoder().decode(pt)).d || '';
        $('h').textContent = 'Jemand hat dir Text geschickt';
        $('text').textContent = text; $('text').classList.remove('hidden');
        $('row').classList.remove('hidden');
        $('copy').onclick = function () { copy(text, $('copy')); };
        $('save').onclick = function () { save(text); };
        var u = /https?:\/\/[^\s]+/.exec(text);
        if (u) { $('open').href = u[0]; $('open').classList.remove('hidden'); }
        if (j.exp) $('info').textContent = 'Verfügbar bis ' + new Date(j.exp * 1000).toLocaleTimeString('de-DE', { hour: '2-digit', minute: '2-digit' }) + ' Uhr';
      });
    });
  }).catch(function (e) {
    fail(e && e.message === 'gone' ? 'Dieser Code ist abgelaufen.' : 'Das hat nicht geklappt.');
  });
})();
