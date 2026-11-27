// Layerwerk 3D Print – Server (Cloudflare Worker)
// Speichert Uploads + Bestellungen in KV, rechnet Preise nach, wickelt die Zahlung über Stripe ab.
import { berechnePreis, mitStandard } from './public/js/preis.js';
import DATEIEN from './dateien.gen.js';

const MAX_BYTES = 25 * 1024 * 1024;           // KV-Grenze pro Eintrag
const UPLOAD_TTL = 60 * 60 * 24 * 60;          // nicht bestellte Uploads verschwinden nach 60 Tagen
const ENDUNGEN = ['stl', '3mf', 'obj'];
const STATUS = ['offen', 'bezahlt', 'im_druck', 'versendet', 'erledigt', 'storniert'];

const json = (d, status = 200, h = {}) => new Response(JSON.stringify(d), { status, headers: { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store', ...h } });
const fehler = (msg, status = 400) => json({ fehler: msg }, status);
const zufall = (n = 16) => [...crypto.getRandomValues(new Uint8Array(n))].map((b) => 'abcdefghijkmnpqrstuvwxyz23456789'[b % 32]).join('');
// Schlüssel, die in KV-Listen neueste zuerst kommen
const neuZuerst = () => (9e12 - Date.now()).toString(36).padStart(9, '0') + zufall(6);

async function hmac(key, text) {
  const k = await crypto.subtle.importKey('raw', new TextEncoder().encode(key), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
  const sig = await crypto.subtle.sign('HMAC', k, new TextEncoder().encode(text));
  return [...new Uint8Array(sig)].map((b) => b.toString(16).padStart(2, '0')).join('');
}
function gleich(a, b) {
  if (a.length !== b.length) return false;
  let d = 0; for (let i = 0; i < a.length; i++) d |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return d === 0;
}

async function config(env) {
  return mitStandard(await env.DATA.get('cfg', 'json'));
}

// ---------- Admin-Anmeldung ----------
async function adminToken(env) {
  const bis = Date.now() + 1000 * 60 * 60 * 24 * 14;
  return bis + '.' + (await hmac(env.ADMIN_PASSWORD, 'admin:' + bis));
}
async function istAdmin(req, env) {
  if (!env.ADMIN_PASSWORD) return false;
  const t = (req.headers.get('authorization') || '').replace(/^Bearer /, '');
  const [bis, sig] = t.split('.');
  if (!bis || !sig || Number(bis) < Date.now()) return false;
  return gleich(sig, await hmac(env.ADMIN_PASSWORD, 'admin:' + bis));
}

// ---------- Stripe ----------
function formular(obj, prefix = '', out = new URLSearchParams()) {
  for (const [k, v] of Object.entries(obj)) {
    const key = prefix ? `${prefix}[${k}]` : k;
    if (v && typeof v === 'object') formular(v, key, out); else if (v !== undefined && v !== null) out.append(key, String(v));
  }
  return out;
}
async function stripe(env, pfad, body) {
  const r = await fetch('https://api.stripe.com/v1/' + pfad, {
    method: body ? 'POST' : 'GET',
    headers: { authorization: 'Bearer ' + env.STRIPE_SECRET_KEY, ...(body ? { 'content-type': 'application/x-www-form-urlencoded' } : {}) },
    body: body ? formular(body) : undefined,
  });
  const d = await r.json();
  if (!r.ok) throw new Error(d.error?.message || 'Stripe-Fehler');
  return d;
}
async function stripeSignaturOk(env, body, header) {
  if (!env.STRIPE_WEBHOOK_SECRET || !header) return false;
  const teile = Object.fromEntries(header.split(',').map((p) => p.split('=')));
  if (!teile.t || !teile.v1 || Math.abs(Date.now() / 1000 - Number(teile.t)) > 600) return false;
  return gleich(teile.v1, await hmac(env.STRIPE_WEBHOOK_SECRET, teile.t + '.' + body));
}

// ---------- Bestellungen ----------
async function ladeBestellung(env, id) { return env.DATA.get('order:' + id, 'json'); }
async function speichereBestellung(env, b) {
  const meta = { nr: b.nr, st: b.status, sum: b.preis.gesamt, at: b.erstellt, k: (b.kunde.name || '').slice(0, 60), m: (b.modell.name || '').slice(0, 80) };
  await env.DATA.put('order:' + b.id, JSON.stringify(b), { metadata: meta });
}
// ---------- Push aufs Handy (ntfy.sh – gratis App, kein Konto nötig) ----------
function kurztext(b) {
  const w = b.wahl, p = b.preis, a = w.anzeige || {}, z = (x) => String(x).replace('.', ',');
  return `${p.menge} × ${(a.material || w.material).split(' – ')[0]} ${w.farbe} · ${z(p.masse.x)} × ${z(p.masse.y)} × ${z(p.masse.z)} mm (${z(Math.round((w.prozent ?? w.skalierung * 100) * 10) / 10)} %)` +
    `\n${(a.festigkeit || w.festigkeit).split(' – ')[0]} (${a.infill ?? '?'} %) · ${(a.qualitaet || w.qualitaet).split(' – ')[0]}` +
    `\nModell: ${b.modell.name}\n${b.kunde.name}, ${b.kunde.ort} · ${p.gesamt.toFixed(2).replace('.', ',')} €` + (b.hinweis ? `\nAnmerkung: ${b.hinweis.slice(0, 200)}` : '');
}
async function push(cfg, titel, text, click, tags = ['printer'], extra = {}) {
  const thema = cfg.push?.thema;
  if (!thema) return false;
  try {
    const r = await fetch('https://ntfy.sh/', { method: 'POST', headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ topic: thema, title: titel, message: text, tags, priority: 4, click, ...extra }) });
    return r.ok;
  } catch { return false; }
}
// Link zur druckfertigen Datei – funktioniert ohne Anmeldung, ist aber pro Auftrag signiert
const druckToken = (env, id) => hmac(env.ADMIN_PASSWORD || 'x', 'druck:' + id);
async function druckLink(env, origin, b) { return `${origin}/api/druck/${b.id}?t=${(await druckToken(env, b.id)).slice(0, 32)}`; }
async function melde(env, cfg, b, origin, titel) {
  const auftrag = `${origin}/admin.html#auftrag=${b.id}`, extra = { actions: [] };
  let text = kurztext(b);
  if (b.druckdatei) {
    const link = await druckLink(env, origin, b);
    extra.attach = link; extra.filename = b.druckdatei.name;
    extra.actions.push({ action: 'view', label: 'Druckdatei laden', url: link });
    const d = b.druckdatei;
    text += d.platten > 1 ? `\nDruckdatei: ${d.proPlatte} Stück pro Platte – ${d.platten}× drucken` : `\nDruckdatei: alle ${b.preis.menge} Stück auf einer Platte`;
  }
  extra.actions.push({ action: 'view', label: 'Auftrag öffnen', url: auftrag });
  return push(cfg || (await config(env)), `${titel}: ${b.nr}`, text, auftrag, titel.startsWith('Bezahlt') ? ['moneybag', 'printer'] : ['package'], extra);
}
function dateinameDruck(b) {
  const w = b.wahl, p = b.preis, a = w.anzeige || {};
  const sauber = (x) => String(x || '').replace(/\.[^.]+$/, '').replace(/[^\w-]+/g, '_').slice(0, 40);
  return `${b.nr}_${sauber(b.modell.name)}_${w.material}_${sauber(w.farbe)}_${Math.round(p.masse.x)}x${Math.round(p.masse.y)}x${Math.round(p.masse.z)}mm_${a.infill ?? ''}pct_${String(a.schicht ?? '').replace('.', '')}mm_x${p.menge}.stl`;
}

async function alsBezahlt(env, b, wie, ref, origin) {
  if (b.status !== 'offen') return b;
  b.status = 'bezahlt'; b.bezahlt = new Date().toISOString(); b.zahlung = { ...b.zahlung, art: wie, ref };
  b.verlauf.push({ at: b.bezahlt, text: 'Zahlung eingegangen (' + wie + ')' });
  await speichereBestellung(env, b);
  if (origin) await melde(env, null, b, origin, 'Bezahlt – bitte drucken');
  return b;
}
function oeffentlich(b) {
  const { intern, ...preis } = b.preis;
  return { nr: b.nr, status: b.status, erstellt: b.erstellt, modell: b.modell, wahl: b.wahl, preis, kunde: { name: b.kunde.name, ort: b.kunde.ort }, sendung: b.sendung || '', zahlung: { art: b.zahlung?.art } };
}

function pruefeKunde(k) {
  const s = (v, n = 120) => String(v || '').trim().slice(0, n);
  const kunde = { name: s(k?.name), email: s(k?.email, 200), strasse: s(k?.strasse), plz: s(k?.plz, 12), ort: s(k?.ort), land: s(k?.land, 40) || 'Österreich', telefon: s(k?.telefon, 40) };
  if (kunde.name.length < 2) throw new Error('Bitte Vor- und Nachnamen angeben.');
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(kunde.email)) throw new Error('Bitte eine gültige E-Mail-Adresse angeben.');
  if (kunde.strasse.length < 3 || kunde.plz.length < 3 || kunde.ort.length < 2) throw new Error('Bitte die vollständige Lieferadresse angeben.');
  return kunde;
}
function pruefeStats(s) {
  const z = (v) => { const n = Number(v); if (!isFinite(n) || n < 0) throw new Error('Ungültige Modelldaten'); return n; };
  return { volumen: z(s?.volumen), flaeche: z(s?.flaeche), x: z(s?.x), y: z(s?.y), z: z(s?.z), dreiecke: Math.floor(z(s?.dreiecke || 0)) };
}

async function bestellen(req, env, url) {
  const d = await req.json().catch(() => null);
  if (!d) return fehler('Ungültige Anfrage');
  const cfg = await config(env);
  let modell, stats;
  try {
    stats = pruefeStats(d.stats);
    if (d.quelle?.typ === 'upload') {
      const up = await env.DATA.get('up:' + d.quelle.id, 'json');
      if (!up) return fehler('Die hochgeladene Datei wurde nicht gefunden – bitte erneut hochladen.');
      modell = { typ: 'upload', id: up.id, name: up.name, datei: up.datei, bytes: up.bytes };
    } else if (d.quelle?.typ === 'vorlage' && /^[a-z0-9-]{1,60}$/.test(d.quelle.id || '')) {
      modell = { typ: 'vorlage', id: d.quelle.id, name: String(d.name || d.quelle.id).slice(0, 80), datei: 'vorlagen/' + d.quelle.id + '.stl' };
    } else return fehler('Kein Modell gewählt');
    const farbe = cfg.farben.find((f) => f.name === d.wahl?.farbe);
    if (!farbe) throw new Error('Farbe nicht verfügbar');
    const wahl = {
      material: String(d.wahl?.material), farbe: farbe.name, farbeHex: farbe.hex,
      festigkeit: String(d.wahl?.festigkeit || 'standard'), qualitaet: String(d.wahl?.qualitaet || 'normal'),
      skalierung: Math.min(100, Math.max(0.001, Number(d.wahl?.skalierung) || 1)), menge: d.wahl?.menge,
      einheit: [1, 10, 25.4, 1000].includes(Number(d.wahl?.einheit)) ? Number(d.wahl.einheit) : 1,
    };
    wahl.prozent = Math.round((wahl.skalierung / wahl.einheit) * 100000) / 1000;
    const preis = berechnePreis(stats, wahl, cfg);
    wahl.menge = preis.menge;
    // Genau die Texte festhalten, die der Kunde gesehen hat (auch wenn du später Einstellungen änderst)
    const mat = cfg.materialien[wahl.material], fest = cfg.festigkeit[wahl.festigkeit] || cfg.festigkeit.standard, qual = cfg.qualitaet[wahl.qualitaet] || cfg.qualitaet.normal;
    wahl.anzeige = {
      material: `${mat.name} – ${mat.text}`, farbe: farbe.name,
      festigkeit: `${fest.name} – ${fest.text}`, infill: Math.round(fest.infill * 100),
      qualitaet: `${qual.name} – ${qual.text}`, schicht: wahl.qualitaet === 'fein' ? 0.12 : 0.2,
      einheit: { 1: 'mm', 10: 'cm', 25.4: 'Zoll', 1000: 'm' }[wahl.einheit],
    };
    const kunde = pruefeKunde(d.kunde);
    if (!d.agb) throw new Error('Bitte AGB und Widerrufsbelehrung bestätigen.');

    const jetzt = new Date();
    const b = {
      id: neuZuerst(), zugang: zufall(20),
      nr: 'LW-' + jetzt.toISOString().slice(2, 10).replace(/-/g, '') + '-' + zufall(4).toUpperCase(),
      status: 'offen', erstellt: jetzt.toISOString(), modell, stats, wahl, preis, kunde,
      hinweis: String(d.hinweis || '').slice(0, 1000), zahlung: { art: env.STRIPE_SECRET_KEY ? 'stripe' : 'ueberweisung' },
      verlauf: [{ at: jetzt.toISOString(), text: 'Bestellung angelegt' }],
    };

    // Upload dauerhaft behalten (ohne Ablaufdatum) und mit der Bestellung verknüpfen
    if (modell.typ === 'upload') {
      const up = await env.DATA.get('up:' + modell.id, 'json');
      const datei = await env.DATA.getWithMetadata('file:' + modell.id, 'arrayBuffer');
      if (datei.value) await env.DATA.put('file:' + modell.id, datei.value, { metadata: datei.metadata });
      up.bestellungen = [...(up.bestellungen || []), b.nr];
      await env.DATA.put('up:' + up.id, JSON.stringify(up), { metadata: uploadMeta(up) });
    }

    let weiter = `${url.origin}/danke.html?b=${b.id}&z=${b.zugang}`;
    if (env.STRIPE_SECRET_KEY) {
      const sess = await stripe(env, 'checkout/sessions', {
        mode: 'payment', customer_email: kunde.email, locale: 'de', client_reference_id: b.id,
        success_url: weiter, cancel_url: `${url.origin}/?abbruch=1`,
        metadata: { bestellung: b.id, nr: b.nr },
        payment_intent_data: { description: `${cfg.shopName} ${b.nr}`, metadata: { bestellung: b.id, nr: b.nr } },
        line_items: [
          { quantity: 1, price_data: { currency: 'eur', unit_amount: Math.round((preis.druck + preis.bearbeitung) * 100),
            product_data: { name: `3D-Druck: ${modell.name}`, description: `${preis.menge} × ${cfg.materialien[wahl.material].name} ${wahl.farbe}, ${preis.masse.x} × ${preis.masse.y} × ${preis.masse.z} mm` } } },
          ...(preis.versand > 0 ? [{ quantity: 1, price_data: { currency: 'eur', unit_amount: Math.round(preis.versand * 100), product_data: { name: 'Versand' } } }] : []),
        ],
      });
      b.zahlung.session = sess.id;
      weiter = sess.url;
    }
    await speichereBestellung(env, b);
    return json({ ok: true, weiter, nr: b.nr, id: b.id, zugang: b.zugang });
  } catch (e) {
    return fehler(e.message || 'Bestellung fehlgeschlagen');
  }
}

// ---------- Uploads ----------
function uploadMeta(up) {
  return { n: up.name.slice(0, 90), b: up.bytes, at: up.erstellt, d: up.stats ? [up.stats.x, up.stats.y, up.stats.z].map((v) => Math.round(v)) : null, o: (up.bestellungen || []).length };
}
async function hochladen(req, env) {
  if (env.UPLOAD_LIMIT) {
    const { success } = await env.UPLOAD_LIMIT.limit({ key: req.headers.get('cf-connecting-ip') || 'x' });
    if (!success) return fehler('Zu viele Uploads in kurzer Zeit – bitte kurz warten.', 429);
  }
  const name = decodeURIComponent(req.headers.get('x-dateiname') || 'modell.stl').replace(/[^\w .()\-äöüÄÖÜß]/g, '_').slice(0, 120);
  const ext = name.split('.').pop().toLowerCase();
  if (!ENDUNGEN.includes(ext)) return fehler('Nur STL, 3MF oder OBJ erlaubt.');
  const len = Number(req.headers.get('content-length') || 0);
  if (len > MAX_BYTES) return fehler('Datei ist größer als 25 MB.', 413);
  const buf = await req.arrayBuffer();
  if (buf.byteLength > MAX_BYTES) return fehler('Datei ist größer als 25 MB.', 413);
  if (buf.byteLength < 84) return fehler('Die Datei ist leer oder beschädigt.');
  let stats = null;
  try { stats = pruefeStats(JSON.parse(decodeURIComponent(req.headers.get('x-stats') || 'null'))); } catch {}
  const id = neuZuerst();
  const up = { id, name, datei: id + '.' + ext, bytes: buf.byteLength, erstellt: new Date().toISOString(), stats, bestellungen: [] };
  await env.DATA.put('file:' + id, buf, { expirationTtl: UPLOAD_TTL, metadata: { name, ext } });
  await env.DATA.put('up:' + id, JSON.stringify(up), { expirationTtl: UPLOAD_TTL, metadata: uploadMeta(up) });
  return json({ ok: true, id });
}

async function liste(env, prefix, limit = 1000) {
  const out = []; let cursor;
  do {
    const r = await env.DATA.list({ prefix, cursor, limit: 1000 });
    out.push(...r.keys); cursor = r.list_complete ? null : r.cursor;
  } while (cursor && out.length < limit);
  return out;
}

// ---------- Admin ----------
async function admin(req, env, url, pfad) {
  if (pfad === '/api/admin/login' && req.method === 'POST') {
    if (!env.ADMIN_PASSWORD) return fehler('ADMIN_PASSWORD ist auf dem Server nicht gesetzt.', 500);
    const { passwort } = await req.json().catch(() => ({}));
    await new Promise((r) => setTimeout(r, 400));
    if (!passwort || !gleich(await hmac('x', passwort), await hmac('x', env.ADMIN_PASSWORD))) return fehler('Falsches Passwort', 401);
    return json({ token: await adminToken(env) });
  }
  if (!(await istAdmin(req, env))) return fehler('Nicht angemeldet', 401);

  if (pfad === '/api/admin/bestellungen') {
    const keys = await liste(env, 'order:', 500);
    const alle = await Promise.all(keys.map((k) => env.DATA.get(k.name, 'json')));
    const auftraege = alle.filter(Boolean);
    for (const b of auftraege) if (b.druckdatei) b.druckLink = await druckLink(env, url.origin, b);
    return json({ bestellungen: auftraege, zahlung: env.STRIPE_SECRET_KEY ? 'stripe' : 'ueberweisung' });
  }
  let m = pfad.match(/^\/api\/admin\/bestellung\/([\w-]+)$/);
  if (m && req.method === 'PATCH') {
    const b = await ladeBestellung(env, m[1]);
    if (!b) return fehler('Nicht gefunden', 404);
    const d = await req.json();
    const jetzt = new Date().toISOString();
    if (d.status && STATUS.includes(d.status) && d.status !== b.status) {
      if (d.status === 'bezahlt' && b.status === 'offen') { b.bezahlt = jetzt; b.zahlung.art = b.zahlung.art + ' (manuell bestätigt)'; }
      b.verlauf.push({ at: jetzt, text: `Status: ${b.status} → ${d.status}` }); b.status = d.status;
    }
    if (typeof d.sendung === 'string') b.sendung = d.sendung.slice(0, 120);
    if (typeof d.notiz === 'string') b.notiz = d.notiz.slice(0, 2000);
    if (d.pruefung) b.pruefung = { ...d.pruefung, at: jetzt };
    await speichereBestellung(env, b);
    return json(b);
  }
  if (m && req.method === 'DELETE') { await env.DATA.delete('order:' + m[1]); await env.DATA.delete('print:' + m[1]); return json({ ok: true }); }

  if (pfad === '/api/admin/push-test' && req.method === 'POST') {
    const ok = await push(await config(env), 'Layerwerk: Test', 'Benachrichtigungen funktionieren! So sieht eine neue Bestellung aus.', url.origin + '/admin.html', ['white_check_mark']);
    return ok ? json({ ok }) : fehler('Senden fehlgeschlagen – ist ein Thema eingetragen und gespeichert?');
  }
  if (pfad === '/api/admin/uploads') {
    const keys = await liste(env, 'up:', 1000);
    return json({ uploads: keys.map((k) => ({ id: k.name.slice(3), ...k.metadata, ablauf: k.expiration ? k.expiration * 1000 : null })) });
  }
  m = pfad.match(/^\/api\/admin\/datei\/([\w-]+)$/);
  if (m && req.method === 'GET') {
    const f = await env.DATA.getWithMetadata('file:' + m[1], 'arrayBuffer');
    if (!f.value) return fehler('Datei nicht mehr vorhanden', 404);
    const name = f.metadata?.name || m[1] + '.stl';
    return new Response(f.value, { headers: { 'content-type': 'application/octet-stream', 'content-disposition': `attachment; filename*=UTF-8''${encodeURIComponent(name)}`, 'x-ext': f.metadata?.ext || 'stl' } });
  }
  if (m && req.method === 'DELETE') {
    await env.DATA.delete('file:' + m[1]); await env.DATA.delete('up:' + m[1]); return json({ ok: true });
  }
  if (pfad === '/api/admin/einstellungen') {
    if (req.method === 'PUT') {
      const neu = await req.json();
      const cfg = mitStandard(neu);
      await env.DATA.put('cfg', JSON.stringify(cfg));
      return json(cfg);
    }
    return json(await config(env));
  }
  return fehler('Unbekannt', 404);
}

const binaer = new Map();
function datei(pfad) {
  if (pfad.endsWith('/')) pfad += 'index.html';
  let f = DATEIEN[pfad] || DATEIEN[pfad + '.html'];
  if (!f) return new Response('Seite nicht gefunden', { status: 404, headers: { 'content-type': 'text/plain; charset=utf-8' } });
  let body = f[1];
  if (f[2]) { if (!binaer.has(pfad)) binaer.set(pfad, Uint8Array.from(atob(f[1]), (c) => c.charCodeAt(0))); body = binaer.get(pfad); }
  const cache = pfad.startsWith('/vorlagen/') || pfad.startsWith('/bilder/') ? 'public, max-age=86400' : 'public, max-age=300';
  return new Response(body, { headers: { 'content-type': f[0], 'cache-control': cache } });
}

export default {
  async fetch(req, env) {
    const url = new URL(req.url), pfad = url.pathname;
    try {
      if (pfad === '/api/einstellungen') {
        const { ueberweisung, push: _p, ...cfg } = await config(env); // Bankdaten/Push-Thema nicht öffentlich
        return json({ ...cfg, zahlung: env.STRIPE_SECRET_KEY ? 'stripe' : 'ueberweisung' });
      }
      if (pfad === '/api/upload' && req.method === 'POST') return await hochladen(req, env);
      if (pfad === '/api/bestellen' && req.method === 'POST') return await bestellen(req, env, url);

      let m = pfad.match(/^\/api\/bestellung\/([\w-]+)$/);
      if (m) {
        let b = await ladeBestellung(env, m[1]);
        if (!b || !gleich(url.searchParams.get('z') || '', b.zugang)) return fehler('Bestellung nicht gefunden', 404);
        if (b.status === 'offen' && b.zahlung?.session && env.STRIPE_SECRET_KEY) {
          const s = await stripe(env, 'checkout/sessions/' + b.zahlung.session).catch(() => null);
          if (s?.payment_status === 'paid') b = await alsBezahlt(env, b, 'stripe', s.payment_intent, url.origin);
        }
        const cfg = await config(env);
        return json({ ...oeffentlich(b), ueberweisung: b.zahlung?.art === 'ueberweisung' ? cfg.ueberweisung : null });
      }

      m = pfad.match(/^\/api\/druckdatei\/([\w-]+)$/);
      if (m && req.method === 'POST') {
        const b = await ladeBestellung(env, m[1]);
        if (!b || !gleich(url.searchParams.get('z') || '', b.zugang)) return fehler('Bestellung nicht gefunden', 404);
        if (b.druckdatei || b.druckdateiFertig) return json({ ok: true });
        const buf = await req.arrayBuffer();
        const n = buf.byteLength >= 84 ? new DataView(buf).getUint32(80, true) : 0;
        if (buf.byteLength > 0 && buf.byteLength <= MAX_BYTES && buf.byteLength === 84 + 50 * n) {
          const name = dateinameDruck(b);
          await env.DATA.put('print:' + b.id, buf, { metadata: { name } });
          b.druckdatei = { name, bytes: buf.byteLength, proPlatte: Number(req.headers.get('x-pro-platte')) || 1, platten: Number(req.headers.get('x-platten')) || 1 };
          b.verlauf.push({ at: new Date().toISOString(), text: 'Druckfertige Datei erstellt' });
        }
        b.druckdateiFertig = true;
        await speichereBestellung(env, b);
        if (b.zahlung.art === 'ueberweisung') await melde(env, null, b, url.origin, 'Neue Bestellung (Überweisung offen)');
        return json({ ok: true });
      }
      m = pfad.match(/^\/api\/druck\/([\w-]+)$/);
      if (m && req.method === 'GET') {
        if (!gleich(url.searchParams.get('t') || '', (await druckToken(env, m[1])).slice(0, 32))) return fehler('Link ungültig', 403);
        const f = await env.DATA.getWithMetadata('print:' + m[1], 'arrayBuffer');
        if (!f.value) return new Response('Keine druckfertige Datei vorhanden – im Dashboard „Druckfertig“ verwenden.', { status: 404, headers: { 'content-type': 'text/plain; charset=utf-8' } });
        return new Response(f.value, { headers: { 'content-type': 'model/stl', 'content-disposition': `attachment; filename*=UTF-8''${encodeURIComponent(f.metadata?.name || m[1] + '.stl')}` } });
      }

      if (pfad === '/api/stripe-webhook' && req.method === 'POST') {
        const body = await req.text();
        if (!(await stripeSignaturOk(env, body, req.headers.get('stripe-signature')))) return fehler('Signatur ungültig', 400);
        const ev = JSON.parse(body);
        if (ev.type === 'checkout.session.completed' || ev.type === 'checkout.session.async_payment_succeeded') {
          const s = ev.data.object, b = await ladeBestellung(env, s.metadata?.bestellung || s.client_reference_id);
          if (b && s.payment_status === 'paid') await alsBezahlt(env, b, 'stripe', s.payment_intent, url.origin);
        }
        return json({ ok: true });
      }
      if (pfad.startsWith('/api/admin/')) return await admin(req, env, url, pfad);
      if (pfad.startsWith('/api/')) return fehler('Unbekannt', 404);
      return datei(pfad);
    } catch (e) {
      return fehler('Serverfehler: ' + (e.message || e), 500);
    }
  },
};
