import { parse, vermessen, Viewer, vorschaubild, endung, ENDUNGEN, MAX_BYTES, druckfertig } from './modell.js';
import { STANDARD, mitStandard, berechnePreis, masse, passtInDrucker, euro } from './preis.js';

const $ = (s) => document.querySelector(s);
const el = (tag, attrs = {}, html = '') => Object.assign(document.createElement(tag), attrs, html ? { innerHTML: html } : {});
const esc = (s) => String(s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
$('#jahr').textContent = new Date().getFullYear();

let cfg = mitStandard(STANDARD);
let viewer = null, aktuell = null;
const wahl = { material: 'PLA', farbe: 'Blau', festigkeit: 'standard', qualitaet: 'normal', menge: 1 };
let einheit = 1, prozent = 100;
const skalierung = () => (einheit * prozent) / 100;

function toast(text, fehler = false) {
  const t = el('div', { className: 'toast' + (fehler ? ' fehler' : '') }); t.textContent = text;
  document.body.append(t); setTimeout(() => t.remove(), 5000);
}

// ---------- Ladescreen ----------
const lade = {
  an(text, sub = '') { $('#lade').classList.add('an'); this.set(0, text, sub); },
  set(p, text, sub) { $('#lade-balken').style.width = Math.round(p * 100) + '%'; if (text) $('#lade-text').textContent = text; if (sub !== undefined) $('#lade-sub').textContent = sub; },
  aus() { $('#lade').classList.remove('an'); },
};
const naechsterFrame = () => new Promise((r) => requestAnimationFrame(() => setTimeout(r, 0)));

// ---------- Einstellungen + Vorlagen ----------
async function start() {
  try { const r = await fetch('/api/einstellungen'); if (r.ok) cfg = mitStandard(await r.json()); } catch {}
  const aktiv = Object.entries(cfg.materialien).filter(([, m]) => m.aktiv !== false);
  wahl.material = aktiv[0]?.[0] || 'PLA';
  wahl.farbe = (cfg.farben.find((f) => f.name === 'Blau') || cfg.farben[0]).name;
  $('#k-hinweis').textContent = cfg.hinweisPreis;
  baueOptionen();
  if (new URLSearchParams(location.search).has('abbruch')) toast('Die Zahlung wurde abgebrochen – deine Bestellung ist nicht abgeschlossen.', true);
  await vorlagenLaden();
}

async function vorlagenLaden() {
  let liste = [];
  try { liste = await (await fetch('vorlagen/vorlagen.json')).json(); } catch { return; }
  const raster = $('#raster');
  const karten = liste.map((v) => {
    const k = el('button', { className: 'vorlage', type: 'button' },
      `<div class="bild"><div class="laedt"></div></div><div class="info"><b>${esc(v.name)}</b><span>${esc(v.text || '')}</span><span class="ab"></span></div>`);
    k.addEventListener('click', () => vorlageOeffnen(v, k));
    raster.append(k);
    return [v, k];
  });
  // Vorschaubilder nacheinander rendern, sobald sie sichtbar werden
  const io = new IntersectionObserver((eintraege) => {
    for (const e of eintraege) if (e.isIntersecting) { io.unobserve(e.target); warteschlange.push(e.target); }
    abarbeiten();
  }, { rootMargin: '300px' });
  const warteschlange = [], map = new Map(karten.map(([v, k]) => [k, v]));
  let laeuft = false;
  async function abarbeiten() {
    if (laeuft) return; laeuft = true;
    while (warteschlange.length) {
      const k = warteschlange.shift(), v = map.get(k);
      try { await vorlageVorbereiten(v); k.querySelector('.bild').innerHTML = `<img alt="${esc(v.name)}" src="${v.bild}">`; k.querySelector('.ab').textContent = 'ab ' + euro(v.abPreis); }
      catch { k.querySelector('.bild').textContent = '–'; }
      await naechsterFrame();
    }
    laeuft = false;
  }
  karten.forEach(([, k]) => io.observe(k));
}

async function vorlageVorbereiten(v) {
  if (v.geo) return v;
  const buf = await (await fetch(v.datei)).arrayBuffer();
  v.geo = parse(buf, endung(v.datei)); v.stats = vermessen(v.geo);
  v.bild = vorschaubild(v.geo);
  try { v.abPreis = berechnePreis(v.stats, { ...wahl, festigkeit: 'leicht', qualitaet: 'normal', menge: 1, skalierung: 1 }, cfg).stueckpreis; } catch { v.abPreis = 0; }
  return v;
}

async function vorlageOeffnen(v) {
  lade.an('Vorlage wird geladen …', v.name);
  try {
    lade.set(0.4); await vorlageVorbereiten(v); lade.set(1);
    zeigeModell({ quelle: { typ: 'vorlage', id: v.id }, name: v.name, geo: v.geo, stats: v.stats, bild: v.bild, herkunft: 'Vorlage' });
  } catch (e) { toast('Vorlage konnte nicht geladen werden.', true); }
  lade.aus();
}

// ---------- Eigener Upload ----------
const drop = $('#drop');
$('#datei').addEventListener('change', (e) => { if (e.target.files[0]) dateiVerarbeiten(e.target.files[0]); e.target.value = ''; });
['dragenter', 'dragover'].forEach((t) => drop.addEventListener(t, (e) => { e.preventDefault(); drop.classList.add('ueber'); }));
['dragleave', 'drop'].forEach((t) => drop.addEventListener(t, (e) => { e.preventDefault(); drop.classList.remove('ueber'); }));
drop.addEventListener('drop', (e) => { const f = e.dataTransfer.files[0]; if (f) dateiVerarbeiten(f); });
window.addEventListener('dragover', (e) => e.preventDefault());
window.addEventListener('drop', (e) => { e.preventDefault(); const f = e.dataTransfer?.files[0]; if (f) dateiVerarbeiten(f); });

function lesen(datei) {
  return new Promise((ok, nein) => {
    const r = new FileReader();
    r.onprogress = (e) => e.lengthComputable && lade.set(0.3 * (e.loaded / e.total));
    r.onload = () => ok(r.result); r.onerror = () => nein(new Error('Datei konnte nicht gelesen werden.'));
    r.readAsArrayBuffer(datei);
  });
}
function hochladen(buf, name, stats) {
  return new Promise((ok, nein) => {
    const x = new XMLHttpRequest();
    x.open('POST', '/api/upload');
    x.setRequestHeader('x-dateiname', encodeURIComponent(name));
    x.setRequestHeader('x-stats', encodeURIComponent(JSON.stringify(stats)));
    x.upload.onprogress = (e) => e.lengthComputable && lade.set(0.55 + 0.45 * (e.loaded / e.total), null, `Sicher hochladen … ${Math.round((e.loaded / e.total) * 100)} %`);
    x.onload = () => { let d = {}; try { d = JSON.parse(x.responseText); } catch {} x.status < 300 ? ok(d) : nein(new Error(d.fehler || 'Upload fehlgeschlagen')); };
    x.onerror = () => nein(new Error('Keine Verbindung zum Server.'));
    x.send(buf);
  });
}

async function dateiVerarbeiten(datei) {
  const ext = endung(datei.name);
  if (!ENDUNGEN.includes(ext)) return toast('Bitte eine STL-, 3MF- oder OBJ-Datei wählen.', true);
  if (datei.size > MAX_BYTES) return toast('Die Datei ist größer als 25 MB. Bitte im Slicer/CAD verkleinern (weniger Polygone).', true);
  lade.an('Modell wird geladen …', datei.name);
  try {
    const buf = await lesen(datei);
    lade.set(0.32, 'Modell wird analysiert …', 'Volumen, Oberfläche und Maße werden berechnet'); await naechsterFrame();
    const geo = parse(buf, ext), stats = vermessen(geo);
    if (!stats.volumen || !stats.dreiecke) throw new Error('Das Modell hat kein Volumen – ist es ein geschlossener Körper?');
    lade.set(0.5, 'Vorschau wird erstellt …', ''); await naechsterFrame();
    const bild = vorschaubild(geo);
    lade.set(0.55, 'Modell wird hochgeladen …', '');
    const { id } = await hochladen(buf, datei.name, stats);
    lade.set(1, 'Fertig!', '');
    zeigeModell({ quelle: { typ: 'upload', id }, name: datei.name.replace(/\.[^.]+$/, ''), geo, stats, bild, herkunft: 'Dein Upload' });
  } catch (e) {
    toast(e.message || 'Das Modell konnte nicht geladen werden.', true);
  } finally { setTimeout(() => lade.aus(), 250); }
}

// ---------- Konfigurator ----------
function zeigeModell(m) {
  aktuell = m;
  $('#konfigurator').classList.add('an');
  if (!viewer) {
    viewer = new Viewer($('#viewer'), { bauraum: cfg.bauraum });
    viewer.autoRotate = true;
  }
  viewer.zeige(m.geo);
  viewer.setFarbe(cfg.farben.find((f) => f.name === wahl.farbe)?.hex || '#2b6fd6');
  $('#k-name').textContent = m.name; $('#v-name').innerHTML = '<b>' + esc(m.name) + '</b>';
  $('#k-quelle').textContent = m.herkunft;
  einheit = 1; $('#k-einheit').value = '1'; prozent = 100; wahl.menge = 1; $('#k-menge').value = 1;
  // Zu große Modelle automatisch auf die maximale Größe verkleinern
  const groesste = Math.max(m.stats.x, m.stats.y, m.stats.z);
  if (groesste > cfg.bauraum) { prozent = Math.floor((cfg.bauraum / groesste) * 1000) / 10; toast(`Dein Modell war größer als der Druckraum – wir haben es auf ${String(prozent).replace('.', ',')} % verkleinert.`); }
  skalaGrenzen();
  aktualisieren(true);
  $('#konfigurator').scrollIntoView({ behavior: 'smooth', block: 'start' });
}

function maxProzent() {
  const g = Math.max(aktuell.stats.x, aktuell.stats.y, aktuell.stats.z) * einheit;
  return Math.floor((cfg.bauraum / g) * 1000) / 10;
}
function skalaGrenzen() {
  const s = $('#k-skala'), mx = maxProzent();
  s.min = Math.min(10, mx); s.max = Math.max(100, Math.min(2000, Math.floor(mx))); s.step = mx < 20 ? 0.1 : 1;
  s.value = prozent;
}

function optionsGruppe(container, eintraege, schluessel) {
  container.innerHTML = '';
  for (const [id, o] of eintraege) {
    const b = el('button', { type: 'button', className: 'option' + (wahl[schluessel] === id ? ' an' : '') }, `<b>${esc(o.name)}</b><small>${esc(o.text || '')}</small>`);
    b.onclick = () => { wahl[schluessel] = id; container.querySelectorAll('.option').forEach((x) => x.classList.remove('an')); b.classList.add('an'); aktualisieren(); };
    container.append(b);
  }
}
function baueOptionen() {
  optionsGruppe($('#k-material'), Object.entries(cfg.materialien).filter(([, m]) => m.aktiv !== false), 'material');
  optionsGruppe($('#k-festigkeit'), Object.entries(cfg.festigkeit), 'festigkeit');
  optionsGruppe($('#k-qualitaet'), Object.entries(cfg.qualitaet), 'qualitaet');
  const fc = $('#k-farben'); fc.innerHTML = '';
  for (const f of cfg.farben) {
    const b = el('button', { type: 'button', className: 'farbe' + (f.name === wahl.farbe ? ' an' : ''), title: f.name, ariaLabel: f.name });
    b.style.background = f.hex;
    b.onclick = () => { wahl.farbe = f.name; fc.querySelectorAll('.farbe').forEach((x) => x.classList.remove('an')); b.classList.add('an'); viewer?.setFarbe(f.hex); aktualisieren(); };
    fc.append(b);
  }
  $('#k-farbe-name').textContent = wahl.farbe;
}

let letzterPreis = null;
function aktualisieren(kamera = false) {
  if (!aktuell) return;
  const s = skalierung(), m = masse(aktuell.stats, s), passt = passtInDrucker(m, cfg);
  const f1 = (x) => x.toLocaleString('de-AT', { maximumFractionDigits: 1 });
  $('#k-skala-wert').textContent = f1(prozent) + ' %';
  $('#v-mass').innerHTML = `<b>${f1(m.x)} × ${f1(m.y)} × ${f1(m.z)}</b> mm`;
  $('#k-farbe-name').textContent = wahl.farbe;
  viewer.setSkalierung(s, kamera); viewer.setFehler(!passt);
  const st = $('#k-masstatus');
  if (passt) {
    st.className = 'status-mass ok';
    st.textContent = Math.max(m.x, m.y, m.z) < 5 ? '⚠ Sehr klein – wurde das Modell vielleicht in cm oder Zoll gezeichnet? Einheit oben umstellen.' : `✓ Passt in den Drucker (max. ${cfg.bauraum} mm je Seite)`;
    if (Math.max(m.x, m.y, m.z) < 5) st.className = 'status-mass nein';
  } else {
    st.className = 'status-mass nein';
    st.textContent = `✕ Zu groß für den Druckraum (${cfg.bauraum} × ${cfg.bauraum} × ${cfg.bauraum} mm). Bitte verkleinern.`;
  }
  const pz = $('#k-preis');
  try {
    const p = berechnePreis(aktuell.stats, { ...wahl, skalierung: s }, cfg);
    letzterPreis = p;
    pz.innerHTML = preisHtml(p);
    $('#k-bestellen').disabled = false;
  } catch (e) {
    letzterPreis = null;
    pz.innerHTML = `<div class="z"><span>${esc(e.message)}</span></div>`;
    $('#k-bestellen').disabled = true;
  }
}
function preisHtml(p) {
  const zeit = p.stundenGesamt < 1 ? Math.max(5, Math.round(p.stundenGesamt * 60)) + ' min' : p.stundenGesamt.toLocaleString('de-AT', { maximumFractionDigits: 1 }) + ' h';
  return `
    <div class="z"><span>Filament</span><span>${p.grammGesamt.toLocaleString('de-AT', { maximumFractionDigits: 0 })} g · ca. ${zeit} Druckzeit</span></div>
    <div class="z"><span>Druck ${p.menge} × ${euro(p.stueckpreis)}${p.rabatt ? ` (−${Math.round(p.rabatt * 100)} % Mengenrabatt)` : ''}</span><span>${euro(p.druck)}</span></div>
    <div class="z"><span>Bearbeitung & Verpackung</span><span>${euro(p.bearbeitung)}</span></div>
    <div class="z"><span>Versand${p.versand === 0 && cfg.versandFreiAb > 0 ? ' (gratis ab ' + euro(cfg.versandFreiAb) + ')' : ' (Österreichische Post)'}</span><span>${p.versand ? euro(p.versand) : 'gratis'}</span></div>
    <div class="gesamt"><span>Gesamt</span><b>${euro(p.gesamt)}</b></div>`;
}

$('#k-skala').addEventListener('input', (e) => { prozent = Number(e.target.value); aktualisieren(); });
$('#k-einheit').addEventListener('change', (e) => { einheit = Number(e.target.value); prozent = Math.min(100, maxProzent()); skalaGrenzen(); aktualisieren(true); });
$('#k-100').onclick = () => { prozent = Math.min(100, maxProzent()); skalaGrenzen(); aktualisieren(true); };
$('#k-max').onclick = () => { prozent = maxProzent(); skalaGrenzen(); aktualisieren(true); };
const menge = (n) => { wahl.menge = Math.max(1, Math.min(cfg.maxMenge, Math.floor(n) || 1)); $('#k-menge').value = wahl.menge; aktualisieren(); };
$('#k-minus').onclick = () => menge(wahl.menge - 1);
$('#k-plus').onclick = () => menge(wahl.menge + 1);
$('#k-menge').addEventListener('change', (e) => menge(Number(e.target.value)));
$('#v-auto').onclick = (e) => { viewer.autoRotate = !viewer.controls.autoRotate; e.currentTarget.classList.toggle('an', viewer.controls.autoRotate); };
let bauraumAn = false;
$('#v-bauraum').onclick = (e) => { bauraumAn = !bauraumAn; e.currentTarget.classList.toggle('an', bauraumAn); viewer.zeigeBauraum(bauraumAn); };
$('#v-reset').onclick = () => { bauraumAn = false; $('#v-bauraum').classList.remove('an'); viewer.kamera(); };

// ---------- Kasse ----------
const kasse = $('#kasse'), form = $('#kasse-form');
$('#k-bestellen').onclick = () => {
  if (!aktuell || !letzterPreis) return;
  const p = letzterPreis, mat = cfg.materialien[wahl.material];
  $('#ks-bild').src = aktuell.bild; $('#ks-name').textContent = aktuell.name;
  $('#ks-details').textContent = `${p.menge} × ${mat.name} ${wahl.farbe} · ${cfg.festigkeit[wahl.festigkeit].name} · ${p.masse.x} × ${p.masse.y} × ${p.masse.z} mm`;
  $('#ks-preis').innerHTML = preisHtml(p);
  $('#ks-zahlen').textContent = cfg.zahlung === 'stripe' ? `Zahlungspflichtig bestellen · ${euro(p.gesamt)}` : `Zahlungspflichtig bestellen (Vorkasse) · ${euro(p.gesamt)}`;
  $('#ks-fehler').textContent = '';
  try { const alt = JSON.parse(localStorage.getItem('lw-adresse') || '{}'); for (const [k, v] of Object.entries(alt)) if (form.elements[k] && !form.elements[k].value) form.elements[k].value = v; } catch {}
  kasse.showModal();
};
form.addEventListener('submit', async (e) => {
  if (e.submitter?.value !== 'zahlen') return;
  e.preventDefault();
  const f = Object.fromEntries(new FormData(form));
  const kunde = { name: f.name, email: f.email, strasse: f.strasse, plz: f.plz, ort: f.ort, land: f.land, telefon: f.telefon };
  try { localStorage.setItem('lw-adresse', JSON.stringify(kunde)); } catch {}
  const btn = $('#ks-zahlen'); btn.disabled = true; $('#ks-fehler').textContent = '';
  try {
    const r = await fetch('/api/bestellen', {
      method: 'POST', headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ quelle: aktuell.quelle, name: aktuell.name, stats: aktuell.stats, wahl: { ...wahl, skalierung: skalierung(), einheit, prozent }, kunde, hinweis: f.hinweis, agb: !!f.agb }),
    });
    const d = await r.json().catch(() => ({}));
    if (!r.ok) throw new Error(d.fehler || 'Bestellung fehlgeschlagen');
    lade.an('Druckdatei wird vorbereitet …', 'Bestellnummer ' + d.nr); lade.set(0.3);
    await naechsterFrame();
    // Druckfertige Datei (bestellte Größe, alle Stück auf der Platte) direkt an den Shop schicken
    let datei = null, info = {};
    try { const r = druckfertig(aktuell.geo, skalierung(), wahl.menge, cfg.bauraum); if (r.buffer.byteLength <= MAX_BYTES) { datei = r.buffer; info = r; } } catch {}
    lade.set(0.6);
    await fetch(`/api/druckdatei/${d.id}?z=${d.zugang}`, { method: 'POST', body: datei || new ArrayBuffer(0),
      headers: { 'x-pro-platte': String(info.proPlatte || 0), 'x-platten': String(info.platten || 0) } }).catch(() => {});
    lade.set(1, cfg.zahlung === 'stripe' ? 'Weiter zur sicheren Zahlung …' : 'Bestellung wird gespeichert …');
    location.href = d.weiter;
  } catch (err) {
    $('#ks-fehler').textContent = err.message; btn.disabled = false;
  }
});

// Marken-Band: weich einblenden + leichte Parallaxe beim Scrollen
(() => {
  const band = document.querySelector('.marke'); if (!band) return;
  const img = band.querySelector('img'), ruhig = matchMedia('(prefers-reduced-motion: reduce)').matches;
  new IntersectionObserver((e) => e[0].isIntersecting && band.classList.add('sichtbar'), { threshold: 0.15 }).observe(band);
  if (ruhig) return;
  let tick = false;
  const lauf = () => {
    tick = false;
    const r = band.getBoundingClientRect(), vh = innerHeight;
    if (r.bottom < 0 || r.top > vh) return;
    const t = (r.top + r.height / 2 - vh / 2) / vh; // -1 … 1
    img.style.setProperty('--px', (t * -60).toFixed(1) + 'px');
    img.style.setProperty('--sk', (1.04 + Math.abs(t) * 0.04).toFixed(3));
  };
  addEventListener('scroll', () => { if (!tick) { tick = true; requestAnimationFrame(lauf); } }, { passive: true });
  lauf();
})();

start();
